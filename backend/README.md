# Smart-glasses target-matching demo backend

## Run

```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn main:app --host 0.0.0.0 --port 8000
```

Set the glasses app backend field to `http://YOUR_LAN_OR_SERVER_IP:8000`.

- `GET /health` — health check
- `GET /api/target/status` — reports whether a target is enrolled
- `POST /api/target/enroll` — enrolls the single face in an uploaded JPEG
- `DELETE /api/target` — clears the enrolled target
- `POST /api/frame` — receives JPEG frames and runs person detection and, when
  enrolled, face matching
- `GET /api/latest-frame` — serves the newest JPEG for the phone preview
- `WS /ws/glasses` — glasses event channel / spoken alerts
- `WS /ws/targets` — companion dashboard events
- `POST /api/test-match` — sends a test event to connected clients

On the glasses, frame one consenting target alone and tap **ENROLL TARGET**.
Enrollment fails unless exactly one face is visible. Then tap **START MATCHING**.
Matching frames emit a `target_matched` event with a normalized face box and
cosine similarity; the glasses draw the box and announce the match. A match
replaces any previous enrollment. **CLEAR TARGET** or restarting the backend
removes it.

The backend uses OpenCV HOG for generic person boxes and the included YuNet/SFace
models for face detection and one-to-one matching. Inference runs off the FastAPI
event loop. It retains only the newest uploaded JPEG in memory for the phone
preview; that frame is replaced by the next upload and is not written to disk.
Reference photos are not retained; only the target embedding remains in backend
memory until cleared or the server exits.

The model files are from OpenCV Zoo: YuNet is MIT-licensed and SFace is licensed
under Apache-2.0; their license texts are included in `models/`.

Use only with the target participant's informed consent. This unauthenticated
HTTP/WebSocket server sends biometric frames over the local network and is for a
trusted test network only; add authentication, TLS, rate limits and access
controls before using it outside that environment. `/api/test-match` remains a
synthetic event endpoint and does not run recognition.
