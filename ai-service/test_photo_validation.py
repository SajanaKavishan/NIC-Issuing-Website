import unittest
from io import BytesIO

from fastapi.testclient import TestClient
from PIL import Image, ImageFilter
from skimage import data

from main import app


class PhotoValidationSmokeTests(unittest.TestCase):
    def setUp(self):
        self.client = TestClient(app)
        self.addCleanup(self.client.close)

    def post_photo(self, image):
        encoded = BytesIO()
        image.save(encoded, format="PNG")
        response = self.client.post(
            "/photo/validate", files={"file": ("test-photo.png", encoded.getvalue(), "image/png")}
        )
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.headers["cache-control"], "no-store")
        return response.json()

    def portrait(self, *, people=1, background="white"):
        # Reframe the public-domain NASA sample distributed with scikit-image.
        head = Image.fromarray(data.astronaut()).crop((155, 40, 292, 186))
        photo = Image.new("RGB", (185 * people, 235), background)
        for index in range(people):
            photo.paste(head, (24 + index * 185, 35))
        return photo

    def test_blank_photo_fails_face_and_sharpness_checks(self):
        result = self.post_photo(Image.new("RGB", (220, 260), "white"))
        self.assertFalse(result["valid"])
        self.assertFalse(result["checks"]["singleFace"])
        self.assertFalse(result["checks"]["sharp"])
        self.assertTrue(result["checks"]["plainBackground"])
        self.assertTrue(result["issues"])

    def test_framed_portrait_passes_all_checks(self):
        result = self.post_photo(self.portrait())
        self.assertTrue(result["valid"], result)
        self.assertEqual(result["score"], 1.0)
        self.assertEqual(result["checks"], {
            "singleFace": True, "eyesVisible": True, "centered": True,
            "sharp": True, "plainBackground": True,
        })
        self.assertEqual(result["issues"], [])

    def test_multiple_faces_fail(self):
        result = self.post_photo(self.portrait(people=2))
        self.assertFalse(result["valid"])
        self.assertFalse(result["checks"]["singleFace"])
        self.assertTrue(any("Remove other faces" in issue for issue in result["issues"]))

    def test_blurred_portrait_and_dark_background_fail(self):
        blurred = self.post_photo(self.portrait().filter(ImageFilter.GaussianBlur(3)))
        self.assertFalse(blurred["checks"]["sharp"], blurred)
        dark = self.post_photo(self.portrait(background="#555555"))
        self.assertFalse(dark["checks"]["plainBackground"], dark)
        self.assertFalse(dark["valid"])

    def test_rejects_unsupported_or_unreadable_uploads(self):
        for content_type, expected in (("application/pdf", 415), ("image/png", 422)):
            response = self.client.post(
                "/photo/validate", files={"file": ("bad-file", b"not an image", content_type)}
            )
            self.assertEqual(response.status_code, expected)
