# Existing backend handoff — details needed for integration

The demo backend in this ZIP is only a mock contract. It must not replace your existing services.

Please map these values from your existing deployment:

| Setting | Required value |
|---|---|
| MediaMTX WHIP publish base | e.g. `https://media.example.com:8889` |
| Stream path format | e.g. `rayneo/{deviceId}/{sessionId}` |
| WHIP auth | bearer token / basic auth / other |
| FastAPI base URL | existing HTTPS API base |
| Snapshot endpoint | exact route + multipart field name |
| Snapshot auth | bearer token / session token |
| WebSocket endpoint | exact WSS route |
| WebSocket auth | header / query / first message |
| Event JSON | one real target-match example |
| Recognition stream consumer | RTSP / WebRTC / internal MediaMTX hook / other |

## Important

Do not send production credentials in chat or commit them into source code. Share endpoint shapes and redacted examples only. Configure secrets locally or through a secure device provisioning mechanism.
