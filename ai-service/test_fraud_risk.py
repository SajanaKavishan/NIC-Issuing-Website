import unittest

from fastapi.testclient import TestClient

from main import app


class FraudRiskSmokeTests(unittest.TestCase):
    def setUp(self):
        self.client = self.enterContext(TestClient(app))

    def score(self, **changes):
        signals = {
            "applicationType": "NEW",
            "age": 27,
            "duplicateContactCount": 0,
            "duplicateAddressCount": 0,
            "recentSubmissionsByUser": 1,
            "photoValid": True,
            "ocrConfidence": 0.92,
        }
        response = self.client.post("/fraud/score", json={**signals, **changes})
        self.assertEqual(response.status_code, 200, response.text)
        return response.json()

    def test_clean_and_shared_household_applications_are_low(self):
        clean = self.score()
        self.assertEqual(clean["riskLevel"], "LOW")
        self.assertEqual(clean["riskScore"], 0)
        self.assertEqual(clean["model"], "isolation-forest-v1")
        shared = self.score(duplicateAddressCount=1, applicationType="LOST", age=None,
                            photoValid=None, ocrConfidence=None)
        self.assertEqual(shared["riskScore"], clean["riskScore"])

    def test_combined_duplicate_signals_are_high_and_explained(self):
        signals = dict(duplicateContactCount=5, duplicateAddressCount=4,
                       recentSubmissionsByUser=7, photoValid=False, ocrConfidence=0.41)
        result = self.score(**signals)
        self.assertEqual(result["riskLevel"], "HIGH")
        self.assertGreaterEqual(result["riskScore"], 65)
        self.assertLessEqual(result["riskScore"], 100)
        for reason in ("Shared contact", "Shared address", "last 30 days", "Photo check", "OCR confidence"):
            self.assertTrue(any(reason in item for item in result["reasons"]))
        self.assertEqual(result, self.score(**signals))

    def test_invalid_count_is_rejected(self):
        response = self.client.post("/fraud/score", json={
            "applicationType": "NEW", "duplicateContactCount": -1, "duplicateAddressCount": 0,
            "recentSubmissionsByUser": 1,
        })
        self.assertEqual(response.status_code, 422)
