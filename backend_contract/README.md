# Backend contract for the RayNeo target demo

The React Native phone companion expects the following endpoints. Adapt the paths to your existing FastAPI service if they differ.

## Health check

`GET /health` → HTTP 200, for example `{ "status": "ok" }`

## Target event WebSocket

`WS /ws/targets`

Example event:

```json
{
  "event": "target_matched",
  "target_id": "person_001",
  "name": "Enrolled target",
  "confidence": 0.96,
  "timestamp": "2026-12-03T09:00:00+05:00"
}
```

The app also accepts other JSON event types and displays them in the event history.

## Video ingest

The companion does not relay video. The glasses app publishes or uploads directly
to the backend; see `ARCHITECTURE_DECISION.md` for the intended topology.

## Important

Do not send a continuous sequence of full-resolution JPEGs over the target-event WebSocket. Keep video ingest and recognition events on separate channels. Use frame sampling, bounded queues, reconnect logic, and server-side rate limits.
