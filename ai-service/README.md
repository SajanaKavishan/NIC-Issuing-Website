# NIC OCR service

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

[EasyOCR setup](https://github.com/JaidedAI/EasyOCR) · [Sri Lanka DRP NIC guidance](https://drp.gov.lk/en/faq.php)
