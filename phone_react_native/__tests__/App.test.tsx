/**
 * @format
 */

import React from 'react';
import ReactTestRenderer from 'react-test-renderer';
import App from '../App';

type MockSocket = {
  readyState: number;
  onopen: WebSocket['onopen'];
  onmessage: WebSocket['onmessage'];
  onerror: WebSocket['onerror'];
  onclose: WebSocket['onclose'];
  close: jest.Mock;
};

const originalWebSocket = globalThis.WebSocket;

jest.mock('react-native-tts', () => ({
  __esModule: true,
  default: {
    getInitStatus: jest.fn().mockResolvedValue('success'),
    setDefaultLanguage: jest.fn().mockResolvedValue('success'),
    speak: jest.fn(),
    stop: jest.fn().mockResolvedValue(true),
  },
}));

jest.mock('react-native-safe-area-context', () => ({
  SafeAreaProvider: ({ children }: { children: React.ReactNode }) => children,
  SafeAreaView: ({ children }: { children: React.ReactNode }) => children,
}));

afterEach(() => {
  globalThis.WebSocket = originalWebSocket;
  jest.restoreAllMocks();
});

test('renders correctly', async () => {
  let app: ReactTestRenderer.ReactTestRenderer | undefined;
  await ReactTestRenderer.act(() => {
    app = ReactTestRenderer.create(<App />);
  });
  expect(JSON.stringify(app?.toJSON())).toContain('RayNeo Target Detection');
});

test('connects to backend events and speaks target matches', async () => {
  const fetchMock = jest
    .spyOn(globalThis, 'fetch')
    .mockResolvedValue({ ok: true, status: 200 } as Response);
  const socket: MockSocket = {
    readyState: 0,
    onopen: null,
    onmessage: null,
    onerror: null,
    onclose: null,
    close: jest.fn(),
  };
  const socketConstructor = jest.fn(() => socket);
  Object.defineProperty(socketConstructor, 'CONNECTING', { value: 0 });
  globalThis.WebSocket = socketConstructor as unknown as typeof WebSocket;

  let app: ReactTestRenderer.ReactTestRenderer | undefined;
  await ReactTestRenderer.act(async () => {
    app = ReactTestRenderer.create(<App />);
    await Promise.resolve();
  });
  await ReactTestRenderer.act(async () => {
    await app?.root.findByProps({ testID: 'connect-backend' }).props.onPress();
  });

  expect(fetchMock).toHaveBeenCalledWith(
    'http://192.168.1.100:8000/health',
    expect.any(Object),
  );
  expect(socketConstructor).toHaveBeenCalledWith(
    'ws://192.168.1.100:8000/ws/targets',
  );

  await ReactTestRenderer.act(async () => {
    socket.readyState = 1;
    socket.onopen?.();
    socket.onmessage?.({
      data: JSON.stringify({
        event: 'target_matched',
        target_id: 'target-1',
        name: 'Test Target',
        confidence: 0.96,
      }),
    } as Parameters<NonNullable<MockSocket['onmessage']>>[0]);
  });

  expect(JSON.stringify(app?.toJSON())).toContain('Test Target');
  expect(
    jest.requireMock('react-native-tts').default.speak,
  ).toHaveBeenCalledWith('A target match was detected. Test Target');
  await ReactTestRenderer.act(() => {
    app?.unmount();
  });
});

test('shows glasses frames and detection boxes from backend events', async () => {
  jest
    .spyOn(globalThis, 'fetch')
    .mockResolvedValue({ ok: true, status: 200 } as Response);
  const socket: MockSocket = {
    readyState: 0,
    onopen: null,
    onmessage: null,
    onerror: null,
    onclose: null,
    close: jest.fn(),
  };
  const socketConstructor = jest.fn(() => socket);
  Object.defineProperty(socketConstructor, 'CONNECTING', { value: 0 });
  globalThis.WebSocket = socketConstructor as unknown as typeof WebSocket;

  let app: ReactTestRenderer.ReactTestRenderer | undefined;
  await ReactTestRenderer.act(async () => {
    app = ReactTestRenderer.create(<App />);
    await Promise.resolve();
  });
  await ReactTestRenderer.act(async () => {
    await app?.root.findByProps({ testID: 'connect-backend' }).props.onPress();
  });
  await ReactTestRenderer.act(async () => {
    socket.readyState = 1;
    socket.onopen?.();
    socket.onmessage?.({
      data: JSON.stringify({
        event: 'person_detection',
        frame_number: 12,
        detections: [
          { label: 'Person', box: { x: 0.1, y: 0.2, width: 0.3, height: 0.4 } },
        ],
      }),
    } as Parameters<NonNullable<MockSocket['onmessage']>>[0]);
  });

  const rendered = JSON.stringify(app?.toJSON());
  expect(rendered).toContain(
    'http://192.168.1.100:8000/api/latest-frame?v=12',
  );
  expect(rendered).toContain('PERSON');
  await ReactTestRenderer.act(() => {
    app?.unmount();
  });
});
