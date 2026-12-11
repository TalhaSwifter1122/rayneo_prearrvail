import asyncio
import unittest
from unittest.mock import AsyncMock, patch

import cv2
import numpy as np
from fastapi import HTTPException

import main


class LatestFrameTests(unittest.TestCase):
    def setUp(self):
        with main.latest_frame_lock:
            self.original_frame = main.latest_frame_jpeg
            main.latest_frame_jpeg = None
        self.original_frame_count = main.frame_count
        image = np.zeros((100, 200, 3), dtype=np.uint8)
        encoded, jpeg = cv2.imencode(".jpg", image)
        self.assertTrue(encoded)
        self.jpeg = jpeg.tobytes()
        self.addCleanup(self.restore_frame)

    def restore_frame(self):
        with main.latest_frame_lock:
            main.latest_frame_jpeg = self.original_frame
        main.frame_count = self.original_frame_count

    def test_latest_frame_returns_404_before_glasses_upload(self):
        with self.assertRaises(HTTPException) as raised:
            asyncio.run(main.get_latest_frame())
        self.assertEqual(raised.exception.status_code, 404)

    def test_frame_upload_becomes_latest_jpeg(self):
        with patch(
            "main.read_jpeg_upload",
            new=AsyncMock(return_value=self.jpeg),
        ), patch.object(main, "detect_people", return_value=[]), patch.object(
            main, "match_enrolled_target", return_value=None
        ):
            result = asyncio.run(main.receive_frame(frame=None))
        response = asyncio.run(main.get_latest_frame())

        self.assertTrue(result["accepted"])
        self.assertEqual(response.media_type, "image/jpeg")
        self.assertEqual(response.body, self.jpeg)


class StubPersonDetector:
    def __init__(self, rectangles):
        self.rectangles = rectangles

    def detectMultiScale(self, image, **kwargs):
        return self.rectangles, ()


class PersonDetectionTests(unittest.TestCase):
    def setUp(self):
        image = np.zeros((100, 200, 3), dtype=np.uint8)
        encoded, jpeg = cv2.imencode(".jpg", image)
        self.assertTrue(encoded)
        self.jpeg = jpeg.tobytes()

    def test_returns_normalized_person_boxes(self):
        rectangles = np.array([[20, 10, 40, 60]])
        with patch.object(main, "person_detector", StubPersonDetector(rectangles)):
            detections = main.detect_people(self.jpeg)

        self.assertEqual(
            detections,
            [
                {
                    "label": "Person",
                    "box": {"x": 0.1, "y": 0.1, "width": 0.2, "height": 0.6},
                }
            ],
        )

    def test_returns_empty_list_when_no_person_is_detected(self):
        with patch.object(main, "person_detector", StubPersonDetector(())):
            self.assertEqual(main.detect_people(self.jpeg), [])

    def test_real_detector_accepts_opencv_arguments(self):
        self.assertIsInstance(main.detect_people(self.jpeg), list)

    def test_rejects_invalid_image_data(self):
        with self.assertRaises(HTTPException) as raised:
            main.detect_people(b"not an image")

        self.assertEqual(raised.exception.status_code, 400)


class TargetFaceMatchingTests(unittest.TestCase):
    def setUp(self):
        with main.target_lock:
            self.original_target = main.target_embedding
        self.addCleanup(self.restore_target)
        image = np.zeros((100, 200, 3), dtype=np.uint8)
        encoded, jpeg = cv2.imencode(".jpg", image)
        self.assertTrue(encoded)
        self.jpeg = jpeg.tobytes()
        self.feature = np.array([[1.0, 0.0]], dtype=np.float32)
        self.box = {"x": 0.2, "y": 0.1, "width": 0.3, "height": 0.4}

    def restore_target(self):
        with main.target_lock:
            main.target_embedding = self.original_target

    def test_enrollment_requires_exactly_one_face(self):
        for faces in ([], [{"feature": self.feature, "box": self.box}] * 2):
            with self.subTest(face_count=len(faces)):
                with patch.object(main, "get_face_features", return_value=faces):
                    with self.assertRaises(HTTPException) as raised:
                        main.enroll_target_image(self.jpeg)

                self.assertEqual(raised.exception.status_code, 422)

    def test_enrollment_keeps_only_the_face_embedding(self):
        face = {"feature": self.feature, "box": self.box}
        with patch.object(main, "get_face_features", return_value=[face]):
            main.enroll_target_image(self.jpeg)

        with main.target_lock:
            self.assertTrue(np.array_equal(main.target_embedding, self.feature))

    def test_match_returns_face_box_only_above_similarity_threshold(self):
        class StubRecognizer:
            score = 0.5

            def match(self, reference, candidate, distance_type):
                return self.score

        face = {"feature": self.feature, "box": self.box}
        recognizer = StubRecognizer()
        with patch.object(main, "target_embedding", self.feature), patch.object(
            main, "get_face_features", return_value=[face]
        ), patch.object(main, "face_recognizer", recognizer):
            matched = main.match_enrolled_target(self.jpeg)
            recognizer.score = main.FACE_MATCH_THRESHOLD - 0.01
            unmatched = main.match_enrolled_target(self.jpeg)

        self.assertEqual(matched, {"similarity": 0.5, "box": self.box})
        self.assertIsNone(unmatched)


if __name__ == "__main__":
    unittest.main()
