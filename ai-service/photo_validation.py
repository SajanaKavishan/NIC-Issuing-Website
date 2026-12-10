from functools import lru_cache
from itertools import product
from pathlib import Path
from threading import Lock

import cv2
import numpy as np
from PIL import Image
from pydantic import BaseModel

CASCADE_LOCK = Lock()
SHARPNESS_THRESHOLD = 45


class PhotoChecks(BaseModel):
    singleFace: bool
    eyesVisible: bool
    centered: bool
    sharp: bool
    plainBackground: bool


class PhotoValidation(BaseModel):
    valid: bool
    score: float
    checks: PhotoChecks
    issues: list[str]


@lru_cache(maxsize=1)
def face_and_eye_cascades():
    directory = Path(cv2.data.haarcascades)
    face = cv2.CascadeClassifier(str(directory / "haarcascade_frontalface_default.xml"))
    eye = cv2.CascadeClassifier(str(directory / "haarcascade_eye_tree_eyeglasses.xml"))
    if face.empty() or eye.empty():
        raise RuntimeError("OpenCV face or eye cascade is missing")
    return face, eye


def eyes_are_visible(face, cascade):
    height, width = face.shape
    eyes = cascade.detectMultiScale(
        face[:int(height * 0.62)], scaleFactor=1.08, minNeighbors=4,
        minSize=(max(8, width // 10), max(8, height // 10)),
    )
    centers = [((x + w / 2) / width, (y + h / 2) / height) for x, y, w, h in eyes]
    left = [eye for eye in centers if 0.1 <= eye[0] < 0.49 and 0.12 <= eye[1] <= 0.55]
    right = [eye for eye in centers if 0.51 < eye[0] <= 0.9 and 0.12 <= eye[1] <= 0.55]
    return any(rx - lx >= 0.2 and abs(ry - ly) <= 0.18 for (lx, ly), (rx, ry) in product(left, right))


def face_is_centered(bounds, width, height):
    x, y, face_width, face_height = bounds
    return (
        0.30 <= face_width / width <= 0.80
        and 0.32 <= face_height / height <= 0.78
        and 0.38 <= (x + face_width / 2) / width <= 0.62
        and 0.26 <= (y + face_height / 2) / height <= 0.60
        and x >= width * 0.03 and x + face_width <= width * 0.97
        and y >= height * 0.03 and y + face_height <= height * 0.97
    )


def photo_is_sharp(region):
    height, width = region.shape
    if min(height, width) < 48:
        return False
    scale = 192 / max(height, width)
    normalized = cv2.resize(
        region, None, fx=scale, fy=scale,
        interpolation=cv2.INTER_AREA if scale < 1 else cv2.INTER_LINEAR,
    )
    return float(cv2.Laplacian(normalized, cv2.CV_64F).var()) >= SHARPNESS_THRESHOLD


def background_is_plain(image):
    height, width = image.shape[:2]
    # Shoulder level often reaches the sides, so inspect the top and upper sides.
    top = max(1, int(height * 0.07))
    side = max(1, int(width * 0.07))
    end = max(top + 1, int(height * 0.65))
    border = np.concatenate((
        image[:top].reshape(-1, 3),
        image[top:end, :side].reshape(-1, 3),
        image[top:end, -side:].reshape(-1, 3),
    ))
    low, median, high = np.percentile(border, [10, 50, 90], axis=0)
    return bool(np.all(median >= 165) and np.all(high - low <= 38))


def validate_photo_image(image: Image.Image) -> PhotoValidation:
    rgb = np.asarray(image)
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
    height, width = gray.shape
    equalized = cv2.equalizeHist(gray)
    centered = eyes_visible = False
    sharpness_region = gray[height // 4:height - height // 4, width // 4:width - width // 4]

    with CASCADE_LOCK:
        face_cascade, eye_cascade = face_and_eye_cascades()
        faces = face_cascade.detectMultiScale(equalized, scaleFactor=1.09, minNeighbors=5, minSize=(24, 24))
        if len(faces) == 1:
            x, y, w, h = faces[0]
            eyes_visible = eyes_are_visible(equalized[y:y + h, x:x + w], eye_cascade)
            centered = face_is_centered(faces[0], width, height)
            sharpness_region = gray[y:y + h, x:x + w]

    checks = PhotoChecks(
        singleFace=len(faces) == 1, eyesVisible=eyes_visible, centered=centered,
        sharp=photo_is_sharp(sharpness_region), plainBackground=background_is_plain(rgb),
    )
    issues = []
    if not checks.singleFace:
        issues.append("Use a front-facing photo of one person. " + (
            "Move closer and face the camera directly." if len(faces) == 0 else "Remove other faces from the frame."
        ))
    else:
        if not checks.eyesVisible:
            issues.append("Look straight at the camera and keep both eyes open and visible.")
        if not checks.centered:
            issues.append("Center your face and leave space around your head. Avoid a tight crop or standing too far away.")
    if not checks.sharp:
        issues.append("Retake the photo in good light and hold the camera steady so your face is in focus.")
    if not checks.plainBackground:
        issues.append("Use a plain, light-colored background without shadows or patterns.")

    values = checks.model_dump().values()
    return PhotoValidation(valid=all(values), score=sum(values) / len(values), checks=checks, issues=issues)
