from functools import lru_cache
from typing import Literal

import numpy as np
from pydantic import BaseModel, Field
from sklearn.ensemble import IsolationForest


class RiskSignals(BaseModel):
    applicationType: Literal["NEW", "RENEW", "LOST"]
    age: int | None = Field(default=None, ge=0, le=130)
    duplicateContactCount: int = Field(ge=0)
    duplicateAddressCount: int = Field(ge=0)
    recentSubmissionsByUser: int = Field(ge=0)
    photoValid: bool | None = None
    ocrConfidence: float | None = Field(default=None, ge=0, le=1)


class RiskResult(BaseModel):
    riskScore: int = Field(ge=0, le=100)
    riskLevel: Literal["LOW", "MEDIUM", "HIGH"]
    reasons: list[str]
    model: str


@lru_cache(maxsize=1)
def risk_model():
    rng = np.random.default_rng(42)
    size = 768
    # Ordinary applications include occasional shared contacts, households and repeat visits.
    samples = np.column_stack((
        rng.choice([0, 1, 2], size, p=[0.90, 0.095, 0.005]),
        rng.choice([0, 1, 2, 3], size, p=[0.68, 0.23, 0.07, 0.02]),
        rng.choice([1, 2, 3], size, p=[0.92, 0.075, 0.005]),
        rng.choice([0, 1], size, p=[0.98, 0.02]),
        rng.choice([0, 1], size, p=[0.96, 0.04]),
    ))
    forest = IsolationForest(n_estimators=48, max_samples=128, random_state=42).fit(samples)
    cutoff = np.percentile(forest.score_samples(samples), 5)
    return forest, cutoff


def score_application(signals: RiskSignals) -> RiskResult:
    contacts = signals.duplicateContactCount
    addresses = signals.duplicateAddressCount
    submissions = signals.recentSubmissionsByUser
    photo_failed = signals.photoValid is False
    low_ocr = signals.ocrConfidence is not None and signals.ocrConfidence < 0.55
    reasons = []
    score = 0

    if contacts > 0:
        score += min(contacts, 3) * 12
        reasons.append(f"Shared contact number on {contacts} other application(s).")
    if addresses > 1:
        score += min(addresses - 1, 3) * 8
        reasons.append(f"Shared address on {addresses} other applications.")
    if submissions > 2:
        score += min(submissions - 2, 3) * 12
        reasons.append(f"Account has {submissions} submissions in the last 30 days.")
    if photo_failed:
        score += 12
        reasons.append("Photo check flagged a quality or framing issue.")
    if low_ocr:
        score += 8
        reasons.append("Document OCR confidence was below 55%.")

    if score >= 24:
        forest, cutoff = risk_model()
        sample = [[min(contacts, 20), min(addresses, 20), min(max(submissions, 1), 20), photo_failed, low_ocr]]
        anomaly = float(forest.score_samples(sample)[0])
        adjustment = min(15, max(0, round((cutoff - anomaly) * 120)))
        if adjustment:
            score += adjustment
            reasons.append("The signal combination was unusual in the synthetic reference model.")

    score = min(score, 100)
    return RiskResult(
        riskScore=score,
        riskLevel="HIGH" if score >= 65 else "MEDIUM" if score >= 30 else "LOW",
        reasons=reasons or ["No elevated signals in the available data."],
        model="isolation-forest-v1",
    )
