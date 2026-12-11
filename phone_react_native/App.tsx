import React, { useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Image,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import Tts from 'react-native-tts';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';

type TargetEvent = Record<string, unknown> & {
  event?: string;
  name?: string;
  target_id?: string | number;
  confidence?: string | number;
  similarity?: string | number;
  timestamp?: string;
  frame_number?: number;
  detections?: unknown;
  box?: unknown;
};

type DetectionBox = {
  x: number;
  y: number;
  width: number;
  height: number;
  matched: boolean;
};

const DEFAULT_BACKEND_URL = 'http://192.168.1.100:8000';
const MAX_EVENTS = 50;

function parseTargetEvent(raw: string): TargetEvent {
  const parsed: unknown = JSON.parse(raw);
  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    throw new Error('Backend event must be a JSON object');
  }
  return parsed as TargetEvent;
}

function formatField(value: unknown): string {
  if (typeof value === 'string' || typeof value === 'number') {
    return String(value);
  }
  return '-';
}

function eventTitle(event: TargetEvent): string {
  if (typeof event.name === 'string' && event.name.trim()) {
    return event.name;
  }
  return formatField(event.event) === '-'
    ? 'Backend event'
    : String(event.event);
}

function parseDetectionBox(value: unknown): Omit<DetectionBox, 'matched'> | null {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    return null;
  }
  const box = value as Record<string, unknown>;
  const { x, y, width, height } = box;
  if (
    typeof x !== 'number' ||
    typeof y !== 'number' ||
    typeof width !== 'number' ||
    typeof height !== 'number' ||
    !Number.isFinite(x) ||
    !Number.isFinite(y) ||
    !Number.isFinite(width) ||
    !Number.isFinite(height) ||
    x < 0 ||
    y < 0 ||
    width <= 0 ||
    height <= 0 ||
    x + width > 1 ||
    y + height > 1
  ) {
    return null;
  }
  return { x, y, width, height };
}

function parseDetectionBoxes(value: unknown): DetectionBox[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.flatMap(item => {
    if (typeof item !== 'object' || item === null || Array.isArray(item)) {
      return [];
    }
    const box = parseDetectionBox((item as Record<string, unknown>).box);
    return box ? [{ ...box, matched: false }] : [];
  });
}

function getBackendEndpoints(input: string): {
  healthUrl: string;
  webSocketUrl: string;
  latestFrameUrl: string;
} {
  const backend = new URL(input.trim());
  if (backend.protocol !== 'http:' && backend.protocol !== 'https:') {
    throw new Error('Use an http or https URL');
  }
  if (backend.username || backend.password) {
    throw new Error('Do not put credentials in the URL');
  }
  if (backend.pathname !== '/') {
    throw new Error('Enter the backend origin without a path');
  }

  const origin = `${backend.protocol}//${backend.host}`;
  const webSocketProtocol = backend.protocol === 'https:' ? 'wss:' : 'ws:';
  return {
    healthUrl: `${origin}/health`,
    webSocketUrl: `${webSocketProtocol}//${backend.host}/ws/targets`,
    latestFrameUrl: `${origin}/api/latest-frame`,
  };
}

function App() {
  const [baseUrl, setBaseUrl] = useState(DEFAULT_BACKEND_URL);
  const [backendConnected, setBackendConnected] = useState(false);
  const [connecting, setConnecting] = useState(false);
  const [status, setStatus] = useState('Ready');
  const [events, setEvents] = useState<TargetEvent[]>([]);
  const [latestFrameUrl, setLatestFrameUrl] = useState<string | null>(null);
  const [detectionBoxes, setDetectionBoxes] = useState<DetectionBox[]>([]);
  const socketRef = useRef<WebSocket | null>(null);
  const connectionAttemptRef = useRef(0);
  const ttsReadyRef = useRef(false);

  useEffect(() => {
    let active = true;
    Tts.getInitStatus()
      .then(() => Tts.setDefaultLanguage('en-US'))
      .then(() => {
        if (active) {
          ttsReadyRef.current = true;
        }
      })
      .catch(() => {
        ttsReadyRef.current = false;
      });

    return () => {
      active = false;
      connectionAttemptRef.current += 1;
      const socket = socketRef.current;
      socketRef.current = null;
      socket?.close(1000, 'App closed');
      Tts.stop().catch(() => undefined);
    };
  }, []);

  const closeSocket = () => {
    const socket = socketRef.current;
    socketRef.current = null;
    if (socket) {
      socket.onopen = null;
      socket.onmessage = null;
      socket.onerror = null;
      socket.onclose = null;
      socket.close(1000, 'Reconnecting');
    }
  };

  const connectBackend = async () => {
    const attempt = ++connectionAttemptRef.current;
    closeSocket();
    setBackendConnected(false);
    setConnecting(true);
    setStatus('Checking backend…');
    setLatestFrameUrl(null);
    setDetectionBoxes([]);

    let endpoints: ReturnType<typeof getBackendEndpoints>;
    try {
      endpoints = getBackendEndpoints(baseUrl);
    } catch (error) {
      setConnecting(false);
      setStatus(
        error instanceof Error ? error.message : 'Enter a valid backend URL',
      );
      return;
    }

    try {
      const controller = new AbortController();
      const healthTimeout = setTimeout(() => controller.abort(), 5000);
      let response: Response;
      try {
        response = await fetch(endpoints.healthUrl, {
          signal: controller.signal,
        });
      } finally {
        clearTimeout(healthTimeout);
      }
      if (!response.ok) {
        throw new Error(`Health endpoint returned ${response.status}`);
      }
      if (attempt !== connectionAttemptRef.current) {
        return;
      }

      const socket = new WebSocket(endpoints.webSocketUrl);
      socketRef.current = socket;
      const socketTimeout = setTimeout(() => {
        if (
          socket.readyState === WebSocket.CONNECTING &&
          socketRef.current === socket
        ) {
          socketRef.current = null;
          socket.onclose = null;
          socket.onerror = null;
          socket.close();
          setBackendConnected(false);
          setConnecting(false);
          setStatus('WebSocket connection timed out');
        }
      }, 8000);

      socket.onopen = () => {
        clearTimeout(socketTimeout);
        if (attempt !== connectionAttemptRef.current) {
          socket.close(1000, 'Superseded connection');
          return;
        }
        setBackendConnected(true);
        setConnecting(false);
        setStatus('Backend connected');
      };

      socket.onmessage = message => {
        if (attempt !== connectionAttemptRef.current) {
          return;
        }
        if (typeof message.data !== 'string') {
          setStatus('Received an unreadable backend event');
          return;
        }

        try {
          const event = parseTargetEvent(message.data);
          setEvents(previous => [event, ...previous].slice(0, MAX_EVENTS));
          if (event.event === 'person_detection') {
            const frameVersion =
              typeof event.frame_number === 'number'
                ? event.frame_number
                : Date.now();
            setLatestFrameUrl(
              `${endpoints.latestFrameUrl}?v=${encodeURIComponent(
                String(frameVersion),
              )}`,
            );
            setDetectionBoxes(parseDetectionBoxes(event.detections));
          } else if (event.event === 'target_matched') {
            const box = parseDetectionBox(event.box);
            if (box) {
              setDetectionBoxes([{ ...box, matched: true }]);
            }
          } else if (event.event === 'target_cleared') {
            setDetectionBoxes([]);
          }
          setStatus(
            typeof event.event === 'string'
              ? event.event
              : 'Backend event received',
          );
          if (event.event === 'target_matched' && ttsReadyRef.current) {
            const name =
              typeof event.name === 'string' && event.name.trim()
                ? ` ${event.name}`
                : '';
            Tts.speak(`A target match was detected.${name}`);
          }
        } catch {
          setStatus('Received an unreadable backend event');
        }
      };

      socket.onerror = () => {
        clearTimeout(socketTimeout);
        if (attempt === connectionAttemptRef.current) {
          setBackendConnected(false);
          setConnecting(false);
          setStatus('WebSocket connection failed');
        }
      };

      socket.onclose = () => {
        clearTimeout(socketTimeout);
        if (socketRef.current === socket) {
          socketRef.current = null;
        }
        if (attempt === connectionAttemptRef.current) {
          setBackendConnected(false);
          setConnecting(false);
          setStatus('WebSocket disconnected');
        }
      };
    } catch (error) {
      if (attempt === connectionAttemptRef.current) {
        setBackendConnected(false);
        setConnecting(false);
        setStatus(
          error instanceof Error
            ? `Backend connection failed: ${error.message}`
            : 'Backend connection failed',
        );
      }
    }
  };

  const webSocketUrl = (() => {
    try {
      return getBackendEndpoints(baseUrl).webSocketUrl;
    } catch {
      return 'Enter a valid backend URL';
    }
  })();

  return (
    <SafeAreaProvider>
      <SafeAreaView style={styles.safeArea}>
        <StatusBar barStyle="dark-content" />
        <KeyboardAvoidingView
          style={styles.flex}
          behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        >
          <ScrollView
            contentContainerStyle={styles.content}
            keyboardShouldPersistTaps="handled"
          >
            <View style={styles.header}>
              <Text style={styles.title}>RayNeo Target Detection</Text>
              <Text style={styles.subtitle}>Phone companion dashboard</Text>
            </View>

            <View style={styles.card}>
              <Text style={styles.sectionTitle}>Device</Text>
              <Text style={styles.deviceStatus}>
                {latestFrameUrl
                  ? 'RayNeo X3 Pro · Frame received'
                  : 'RayNeo X3 Pro · Waiting for frames'}
              </Text>
              <Text style={styles.bodyText}>
                Connect the phone and glasses to the same Wi-Fi and use the
                same backend URL in both apps. The glasses send frames to the
                backend; this app displays the latest frame and its results.
              </Text>
              <View style={styles.notice}>
                <Text style={styles.noticeTitle}>Connection path</Text>
                <Text style={styles.noticeText}>
                  Glasses → FastAPI backend → phone app. The Mac backend must
                  remain running for detection and target matching.
                </Text>
              </View>
            </View>

            <View style={styles.card}>
              <Text style={styles.sectionTitle}>Glasses camera</Text>
              {latestFrameUrl ? (
                <View style={styles.previewContainer}>
                  <Image
                    accessibilityLabel="Latest glasses camera frame"
                    onError={() =>
                      setStatus('Could not load the latest glasses frame')
                    }
                    resizeMode="stretch"
                    source={{ uri: latestFrameUrl }}
                    style={styles.previewImage}
                  />
                  <View pointerEvents="none" style={styles.previewOverlay}>
                    {detectionBoxes.map((box, index) => (
                      <View
                        key={`${box.x}-${box.y}-${index}`}
                        style={[
                          styles.detectionBox,
                          {
                            left: `${box.x * 100}%`,
                            top: `${box.y * 100}%`,
                            width: `${box.width * 100}%`,
                            height: `${box.height * 100}%`,
                          },
                          box.matched && styles.matchedBox,
                        ]}
                      >
                        <Text
                          style={[
                            styles.boxLabel,
                            box.matched && styles.matchedBoxLabel,
                          ]}
                        >
                          {box.matched ? 'MATCH' : 'PERSON'}
                        </Text>
                      </View>
                    ))}
                  </View>
                </View>
              ) : (
                <View style={styles.previewEmpty}>
                  <Text style={styles.emptyText}>
                    Waiting for a frame. Start matching on the glasses.
                  </Text>
                </View>
              )}
              <Text style={styles.previewHint}>
                Preview updates as the glasses upload frames (about once per
                second).
              </Text>
            </View>

            <View style={styles.card}>
              <Text style={styles.sectionTitle}>Backend</Text>
              <Text style={styles.inputLabel}>FastAPI base URL</Text>
              <TextInput
                value={baseUrl}
                onChangeText={setBaseUrl}
                autoCapitalize="none"
                autoCorrect={false}
                keyboardType="url"
                placeholder="http://192.168.1.100:8000"
                placeholderTextColor={colors.muted}
                style={styles.input}
                accessibilityLabel="FastAPI base URL"
              />
              <Pressable
                accessibilityRole="button"
                testID="connect-backend"
                disabled={connecting}
                onPress={connectBackend}
                style={({ pressed }) => [
                  styles.primaryButton,
                  pressed && styles.buttonPressed,
                  connecting && styles.buttonDisabled,
                ]}
              >
                {connecting ? (
                  <ActivityIndicator color={colors.white} />
                ) : (
                  <Text style={styles.primaryButtonText}>
                    {backendConnected ? 'Reconnect backend' : 'Connect backend'}
                  </Text>
                )}
              </Pressable>
              <Text style={styles.endpointText}>WebSocket: {webSocketUrl}</Text>
            </View>

            <View style={styles.statusRow}>
              <View
                style={[
                  styles.statusDot,
                  backendConnected ? styles.statusConnected : styles.statusIdle,
                ]}
              />
              <View style={styles.statusCopy}>
                <Text style={styles.statusTitle}>System status</Text>
                <Text style={styles.statusText}>{status}</Text>
              </View>
            </View>

            <View style={styles.eventsHeader}>
              <Text style={styles.sectionTitle}>Recognition events</Text>
              <Text style={styles.eventCount}>{events.length}</Text>
            </View>

            {events.length === 0 ? (
              <View style={styles.emptyState}>
                <Text style={styles.emptyText}>
                  No target events received yet
                </Text>
              </View>
            ) : (
              events.map((event, index) => (
                <View
                  key={`${formatField(event.target_id)}-${formatField(
                    event.timestamp,
                  )}-${index}`}
                  style={styles.eventCard}
                >
                  <View
                    style={[
                      styles.eventMarker,
                      event.event === 'target_matched' &&
                        styles.eventMarkerMatched,
                    ]}
                  />
                  <View style={styles.eventContent}>
                    <Text style={styles.eventTitle}>{eventTitle(event)}</Text>
                    <Text style={styles.eventDetails}>
                      ID: {formatField(event.target_id)} ·{' '}
                      {event.event === 'target_matched'
                        ? 'Similarity'
                        : 'Confidence'}
                      :{' '}
                      {formatField(
                        event.event === 'target_matched'
                          ? event.similarity ?? event.confidence
                          : event.confidence,
                      )}
                    </Text>
                    {typeof event.timestamp === 'string' && (
                      <Text style={styles.eventTimestamp}>
                        {event.timestamp}
                      </Text>
                    )}
                  </View>
                </View>
              ))
            )}
          </ScrollView>
        </KeyboardAvoidingView>
      </SafeAreaView>
    </SafeAreaProvider>
  );
}

const colors = {
  background: '#F3F6F7',
  card: '#FFFFFF',
  ink: '#14242B',
  muted: '#718087',
  teal: '#087F72',
  tealPale: '#DDF3EF',
  line: '#E4EAEC',
  white: '#FFFFFF',
};

const styles = StyleSheet.create({
  flex: { flex: 1 },
  safeArea: { flex: 1, backgroundColor: colors.background },
  content: { padding: 18, paddingBottom: 36 },
  header: { marginBottom: 16 },
  title: { color: colors.ink, fontSize: 24, fontWeight: '700' },
  subtitle: { color: colors.muted, fontSize: 14, marginTop: 4 },
  card: {
    backgroundColor: colors.card,
    borderRadius: 16,
    marginBottom: 14,
    padding: 16,
    shadowColor: '#15242B',
    shadowOffset: { width: 0, height: 2 },
    shadowOpacity: 0.06,
    shadowRadius: 8,
    elevation: 2,
  },
  sectionTitle: { color: colors.ink, fontSize: 17, fontWeight: '700' },
  deviceStatus: {
    color: colors.ink,
    fontSize: 14,
    fontWeight: '600',
    marginTop: 8,
  },
  bodyText: {
    color: colors.muted,
    fontSize: 13,
    lineHeight: 19,
    marginTop: 10,
  },
  notice: {
    backgroundColor: '#FFF8E8',
    borderRadius: 10,
    marginTop: 14,
    padding: 12,
  },
  noticeTitle: { color: '#765A18', fontSize: 13, fontWeight: '700' },
  noticeText: { color: '#765A18', fontSize: 12, lineHeight: 17, marginTop: 4 },
  previewContainer: {
    aspectRatio: 16 / 9,
    backgroundColor: '#0B1118',
    marginTop: 12,
    overflow: 'hidden',
    position: 'relative',
    width: '100%',
  },
  previewImage: { height: '100%', position: 'absolute', width: '100%' },
  previewOverlay: {
    bottom: 0,
    left: 0,
    position: 'absolute',
    right: 0,
    top: 0,
  },
  previewEmpty: {
    alignItems: 'center',
    aspectRatio: 16 / 9,
    backgroundColor: '#E8EEF0',
    justifyContent: 'center',
    marginTop: 12,
    padding: 18,
  },
  previewHint: { color: colors.muted, fontSize: 12, marginTop: 9 },
  detectionBox: {
    borderColor: '#22D3EE',
    borderWidth: 2,
    position: 'absolute',
  },
  matchedBox: { borderColor: '#43F28B' },
  boxLabel: {
    alignSelf: 'flex-start',
    backgroundColor: '#22D3EE',
    color: '#102129',
    fontSize: 9,
    fontWeight: '700',
    paddingHorizontal: 3,
    paddingVertical: 1,
  },
  matchedBoxLabel: { backgroundColor: '#43F28B' },
  inputLabel: {
    color: colors.muted,
    fontSize: 12,
    marginBottom: 6,
    marginTop: 14,
  },
  input: {
    borderColor: colors.line,
    borderRadius: 10,
    borderWidth: 1,
    color: colors.ink,
    fontSize: 14,
    minHeight: 46,
    paddingHorizontal: 12,
  },
  primaryButton: {
    alignItems: 'center',
    backgroundColor: colors.teal,
    borderRadius: 10,
    justifyContent: 'center',
    marginTop: 12,
    minHeight: 46,
  },
  primaryButtonText: { color: colors.white, fontSize: 15, fontWeight: '700' },
  buttonPressed: { opacity: 0.82 },
  buttonDisabled: { opacity: 0.6 },
  endpointText: { color: colors.muted, fontSize: 11, marginTop: 11 },
  statusRow: {
    alignItems: 'center',
    flexDirection: 'row',
    marginVertical: 8,
    paddingHorizontal: 2,
    paddingVertical: 7,
  },
  statusDot: { borderRadius: 6, height: 12, width: 12 },
  statusConnected: { backgroundColor: colors.teal },
  statusIdle: { backgroundColor: '#A8B3B7' },
  statusCopy: { marginLeft: 10 },
  statusTitle: { color: colors.ink, fontSize: 14, fontWeight: '700' },
  statusText: { color: colors.muted, fontSize: 13, marginTop: 2 },
  eventsHeader: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginBottom: 8,
    marginTop: 8,
  },
  eventCount: { color: colors.muted, fontSize: 13 },
  emptyState: {
    alignItems: 'center',
    backgroundColor: colors.card,
    borderRadius: 14,
    padding: 24,
  },
  emptyText: { color: colors.muted, fontSize: 14 },
  eventCard: {
    alignItems: 'flex-start',
    backgroundColor: colors.card,
    borderColor: colors.line,
    borderRadius: 12,
    borderWidth: 1,
    flexDirection: 'row',
    marginBottom: 8,
    padding: 13,
  },
  eventMarker: {
    backgroundColor: '#A8B3B7',
    borderRadius: 6,
    height: 12,
    marginRight: 11,
    marginTop: 4,
    width: 12,
  },
  eventMarkerMatched: { backgroundColor: colors.teal },
  eventContent: { flex: 1 },
  eventTitle: { color: colors.ink, fontSize: 14, fontWeight: '700' },
  eventDetails: { color: colors.muted, fontSize: 12, marginTop: 5 },
  eventTimestamp: { color: colors.muted, fontSize: 11, marginTop: 4 },
});

export default App;
