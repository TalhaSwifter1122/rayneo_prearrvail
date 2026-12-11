"""Local person-detection demo backend for smart glasses."""
from __future__ import annotations

import asyncio
from datetime import datetime, timezone
from pathlib import Path
from threading import Lock
from typing import Optional, Set

import cv2
import numpy as np
from fastapi import FastAPI, File, HTTPException, UploadFile, WebSocket, WebSocketDisconnect
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import Response

app = FastAPI(title="Smart Glasses Person Detection Demo", version="0.2.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)

clients: Set[WebSocket] = set()
frame_count = 0
MAX_FRAME_BYTES = 8 * 1024 * 1024
MAX_FRAME_PIXELS = 16_000_000
MAX_DETECTION_WIDTH = 720
FACE_MATCH_THRESHOLD = 0.363

model_dir = Path(__file__).resolve().parent / "models"
face_detector = cv2.FaceDetectorYN.create(
    str(model_dir / "face_detection_yunet_2023mar.onnx"),
    "",
    (320, 320),
    0.9,
    0.3,
    5000,
)
face_recognizer = cv2.FaceRecognizerSF.create(
    str(model_dir / "face_recognition_sface_2021dec.onnx"),
    "",
)

person_detector = cv2.HOGDescriptor()
person_detector.setSVMDetector(cv2.HOGDescriptor_getDefaultPeopleDetector())
detector_lock = Lock()
face_model_lock = Lock()
target_lock = Lock()
target_embedding: Optional[np.ndarray] = None
latest_frame_lock = Lock()
latest_frame_jpeg: Optional[bytes] = None


@app.get("/health")
async def health():
    return {
        "status": "ok",
        "service": "smart-glasses-person-detection-demo",
        "utc": datetime.now(timezone.utc).isoformat(),
        "frames_received": frame_count,
    }


@app.get("/api/latest-frame")
async def get_latest_frame() -> Response:
    with latest_frame_lock:
        jpeg = latest_frame_jpeg
    if jpeg is None:
        raise HTTPException(404, "No glasses frame has been received")
    return Response(
        content=jpeg,
        media_type="image/jpeg",
        headers={"Cache-Control": "no-store"},
    )


async def broadcast(payload: dict):
    stale = []
    for ws in list(clients):
        try:
            await ws.send_json(payload)
        except (OSError, RuntimeError, WebSocketDisconnect):
            stale.append(ws)
    for ws in stale:
        clients.discard(ws)


@app.websocket("/ws/glasses")
async def glasses_events(ws: WebSocket):
    await ws.accept()
    clients.add(ws)
    with target_lock:
        target_enrolled = target_embedding is not None
    await ws.send_json(
        {
            "event": "status",
            "message": "Target enrolled" if target_enrolled else "Enroll a target before matching",
        }
    )
    try:
        while True:
            await ws.receive_text()
    except WebSocketDisconnect:
        clients.discard(ws)


@app.websocket("/ws/targets")
async def target_events(ws: WebSocket):
    await ws.accept()
    clients.add(ws)
    await ws.send_json({"event": "status", "message": "Target event channel connected"})
    try:
        while True:
            await ws.receive_text()
    except WebSocketDisconnect:
        clients.discard(ws)


def detect_people(jpeg: bytes) -> list[dict]:
    image = decode_jpeg(jpeg)
    image_height, image_width = image.shape[:2]

    if image_width > MAX_DETECTION_WIDTH:
        scale = MAX_DETECTION_WIDTH / image_width
        image = cv2.resize(
            image,
            (MAX_DETECTION_WIDTH, max(1, round(image_height * scale))),
            interpolation=cv2.INTER_AREA,
        )
        image_height, image_width = image.shape[:2]

    with detector_lock:
        rectangles, _ = person_detector.detectMultiScale(
            image,
            hitThreshold=0,
            winStride=(8, 8),
            padding=(8, 8),
            scale=1.05,
            groupThreshold=2,
        )

    detections = []
    for x, y, width, height in rectangles:
        left = max(0, int(x))
        top = max(0, int(y))
        right = min(image_width, int(x + width))
        bottom = min(image_height, int(y + height))
        if right <= left or bottom <= top:
            continue
        detections.append(
            {
                "label": "Person",
                "box": {
                    "x": round(left / image_width, 4),
                    "y": round(top / image_height, 4),
                    "width": round((right - left) / image_width, 4),
                    "height": round((bottom - top) / image_height, 4),
                },
            }
        )
    return detections


def decode_jpeg(jpeg: bytes) -> np.ndarray:
    encoded = np.frombuffer(jpeg, dtype=np.uint8)
    image = cv2.imdecode(encoded, cv2.IMREAD_COLOR)
    if image is None:
        raise HTTPException(400, "The uploaded frame is not a valid image")

    image_height, image_width = image.shape[:2]
    if image_width <= 0 or image_height <= 0 or image_width * image_height > MAX_FRAME_PIXELS:
        raise HTTPException(413, "Frame dimensions are invalid or too large")
    return image


def get_face_features(image: np.ndarray) -> list[dict]:
    image_height, image_width = image.shape[:2]
    with face_model_lock:
        face_detector.setInputSize((image_width, image_height))
        _, faces = face_detector.detect(image)
        if faces is None:
            return []

        results = []
        for face in faces:
            aligned = face_recognizer.alignCrop(image, face)
            feature = face_recognizer.feature(aligned)
            x, y, width, height = (float(value) for value in face[:4])
            left = max(0.0, x)
            top = max(0.0, y)
            right = min(float(image_width), x + width)
            bottom = min(float(image_height), y + height)
            if right <= left or bottom <= top:
                continue
            results.append(
                {
                    "feature": feature,
                    "box": {
                        "x": round(left / image_width, 4),
                        "y": round(top / image_height, 4),
                        "width": round((right - left) / image_width, 4),
                        "height": round((bottom - top) / image_height, 4),
                    },
                }
            )
    return results


def enroll_target_image(jpeg: bytes) -> None:
    image = decode_jpeg(jpeg)
    faces = get_face_features(image)
    if len(faces) != 1:
        raise HTTPException(422, "Enrollment needs exactly one clear face in frame")

    global target_embedding
    with target_lock:
        target_embedding = faces[0]["feature"].copy()


def match_enrolled_target(jpeg: bytes) -> Optional[dict]:
    with target_lock:
        reference = target_embedding.copy() if target_embedding is not None else None
    if reference is None:
        return None

    image = decode_jpeg(jpeg)
    best_match = None
    for face in get_face_features(image):
        similarity = float(
            face_recognizer.match(reference, face["feature"], cv2.FaceRecognizerSF_FR_COSINE)
        )
        if best_match is None or similarity > best_match["similarity"]:
            best_match = {"similarity": similarity, "box": face["box"]}

    if best_match is None or best_match["similarity"] < FACE_MATCH_THRESHOLD:
        return None
    return best_match


async def read_jpeg_upload(frame: UploadFile) -> bytes:
    if frame.content_type not in ("image/jpeg", "image/jpg", "application/octet-stream"):
        raise HTTPException(415, "Upload a JPEG frame")
    data = await frame.read(MAX_FRAME_BYTES + 1)
    if not data or len(data) > MAX_FRAME_BYTES:
        raise HTTPException(413, "Frame is empty or exceeds 8 MB")
    return data


@app.post("/api/frame")
async def receive_frame(frame: UploadFile = File(...)):
    global frame_count, latest_frame_jpeg
    data = await read_jpeg_upload(frame)
    with latest_frame_lock:
        latest_frame_jpeg = data
    detections, match = await asyncio.gather(
        asyncio.to_thread(detect_people, data),
        asyncio.to_thread(match_enrolled_target, data),
    )
    frame_count += 1
    event = {
        "event": "person_detection",
        "event_id": f"frame_{frame_count}",
        "frame_number": frame_count,
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "detections": detections,
    }
    with target_lock:
        event["target_enrolled"] = target_embedding is not None
    await broadcast(event)
    if match is not None:
        await broadcast(
            {
                "event": "target_matched",
                "target_id": "enrolled_target",
                "name": "Enrolled target",
                "similarity": round(match["similarity"], 4),
                "box": match["box"],
                "frame_number": frame_count,
            }
        )
    return {
        "accepted": True,
        "frame_number": frame_count,
        "bytes": len(data),
        "person_detected": bool(detections),
        "person_count": len(detections),
        "target_matched": match is not None,
    }


@app.get("/api/target/status")
async def target_status():
    with target_lock:
        return {"enrolled": target_embedding is not None}


@app.post("/api/target/enroll")
async def target_enroll(frame: UploadFile = File(...)):
    data = await read_jpeg_upload(frame)
    await asyncio.to_thread(enroll_target_image, data)
    await broadcast({"event": "target_enrolled", "name": "Enrolled target"})
    return {"enrolled": True, "name": "Enrolled target"}


@app.delete("/api/target")
async def clear_target():
    global target_embedding
    with target_lock:
        target_embedding = None
    await broadcast({"event": "target_cleared"})
    return {"enrolled": False}


@app.post("/api/test-match")
async def test_match():
    """Test legacy match-alert delivery without image recognition."""
    event = {
        "event": "target_matched",
        "target_id": "demo_subject_001",
        "name": "Demo Target",
        "confidence": 0.96,
    }
    await broadcast(event)
    return {"sent": True, "event": event}
