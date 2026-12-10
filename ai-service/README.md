# NIC OCR and photo validation service

From the repository root in PowerShell, with a supported 64-bit Python 3.12 installation, run

```powershell
cd ai-service
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install torch torchvision --index-url https://download.pytorch.org/whl/cpu
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -c "from easyocr import Reader; Reader(['en'], gpu=False)"
.\.venv\Scripts\uvicorn.exe main:app --port 8000
```

The equivalent command in an activated environment is `uvicorn main:app --port 8000`. The one-time model download prepares EasyOCR for offline use. Run the download and server under the same OS account so the server can read the cached weights.

```powershell
curl.exe -fsS http://localhost:8000/health
curl.exe -fsS -F "file=@sample.pdf;type=application/pdf" http://localhost:8000/ocr/extract
```

Spring Boot defaults to `http://localhost:8000`. Set `AI_SERVICE_URL` on the Spring Boot process if the OCR service runs elsewhere. Keep FastAPI on loopback or a private network and route citizen requests through the authenticated Spring endpoint.

The scanner processes JPEG, PNG, and the first three pages of PDFs up to 5 MB. It is tuned for printed English fields on Sri Lankan NICs and birth certificates. Sinhala-only, handwritten, blurred, or unlabeled fields may need manual entry. Missing fields are returned as empty strings. Confidence summarizes the recognized text and does not verify any identity or field. Review extracted values before using them. The OCR service does not retain uploads.

## Photo validation

Re-run the requirements install in the virtual environment when upgrading an existing OCR installation. Photo validation uses NumPy and the face and eye cascades bundled with OpenCV 4 headless. OpenCV 5 moved those cascades to its contrib package. [OpenCV migration guide](https://github.com/opencv/opencv/wiki/OpenCV-4-to-5-migration)

```powershell
curl.exe -fsS -F "file=@photo.jpg;type=image/jpeg" http://localhost:8000/photo/validate
```

The endpoint accepts JPG and PNG up to 5 MB. It checks for one frontal face, visible eyes, framing, sharpness, and a uniform light border background. The score is the fraction of checks passed. Results are advisory, and uploads are processed transiently.

To run the photo smoke tests from `ai-service`, run

```powershell
.\.venv\Scripts\python.exe -m pip install httpx
.\.venv\Scripts\python.exe -m unittest -v test_photo_validation
```

The smoke test uses a synthetic blank and a reframed [NASA portrait bundled by scikit-image](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.astronaut). It runs the bundled OpenCV cascades independently of the EasyOCR model weights.

[EasyOCR setup](https://github.com/JaidedAI/EasyOCR) · [Sri Lanka DRP NIC guidance](https://drp.gov.lk/en/faq.php)

## Application risk scoring

Re-run the requirements install to add scikit-learn. Startup fits a seeded Isolation Forest on synthetic normal application signals. Explicit rules score repeated contacts, addresses and recent account submissions, and include document quality results when available. The model can add up to 15 points for unusual combinations. The score is a triage indicator for manual review. Age and application type are accepted as context and carry zero weight.

```powershell
$signals = @{
    applicationType = "NEW"; age = 27; duplicateContactCount = 0
    duplicateAddressCount = 0; recentSubmissionsByUser = 1
    photoValid = $true; ocrConfidence = 0.92
} | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://localhost:8000/fraud/score -ContentType application/json -Body $signals
.\.venv\Scripts\python.exe -m pip install httpx
.\.venv\Scripts\python.exe -m unittest -v test_fraud_risk
```

The staff overview counts matching contacts and addresses across all three application types. Duplicate counts exclude the current row. Recent account submissions cover the preceding 30 days and use recorded submission times. Older rows with unknown dates still count toward contact and address matches.

Spring sends only signal values to the model. Photo and OCR results are matched to the same uploaded bytes and account on the same Spring instance within 30 minutes, then saved with the application. Missing results are neutral. The overview uses deterministic local rules if remote scoring is unavailable and displays the active scoring method. [Isolation Forest documentation](https://scikit-learn.org/stable/modules/generated/sklearn.ensemble.IsolationForest.html)
