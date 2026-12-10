import math
import re
from contextlib import asynccontextmanager, closing
from datetime import date
from functools import lru_cache
from io import BytesIO
from statistics import mean
from threading import Lock

import pypdfium2 as pdfium
from fastapi import FastAPI, File, HTTPException, Response, UploadFile
from PIL import Image, ImageOps, UnidentifiedImageError
from pydantic import BaseModel
from fraud_risk import RiskSignals, RiskResult, risk_model, score_application
from photo_validation import PhotoValidation, validate_photo_image

MAX_BYTES = 5 * 1024 * 1024
MAX_IMAGE_PIXELS = 20_000_000
MAX_SIDE = 2200
MAX_PDF_PAGES = 3
IMAGE_FORMATS = {"image/jpeg": "JPEG", "image/png": "PNG"}
OCR_LOCK = Lock()

FIELD_LABELS = {
    "fullName": r"full name(?: of (?:the )?child)?|name in full|name of (?:the )?child|child(?:'s)? name|name(?!\s+(?:of|and|with)\b)",
    "dateOfBirth": r"date of birth|birth date|d\s*\.?\s*o\s*\.?\s*b\.?",
    "address": r"permanent address|residential address|present address|place of residence|address",
    "oldNicNumber": r"(?:old )?(?:national identity card|n\s*\.?\s*i\s*\.?\s*c\.?|identity card|id card)\s*(?:number|no\.?)?",
}
NEXT_FIELD = re.compile(
    r"^(?:" + "|".join(FIELD_LABELS.values())
    + r"|sex|gender|place of birth|date of registration|date of issue|registration (?:number|no\.?)"
    + r"|father(?:'s)?\b|mother(?:'s)?\b|informant\b|registrar\b|signature\b|district\b|division\b)"
    + r"(?:\s|[:.\-]|$)",
    re.IGNORECASE,
)
FIELD_PATTERNS = {
    field: re.compile(rf"^(?:{label})(?:\s*[:\-–]\s*|\s+|$)(.*)$", re.IGNORECASE)
    for field, label in FIELD_LABELS.items()
}
NUMBERED_LABEL = re.compile(r"^\d{1,2}[.)]\s+")
NIC_NUMBER = re.compile(r"(?<![A-Z0-9])(?:[0-9]{9}\s*[VX]|[0-9]{12})(?![A-Z0-9])", re.IGNORECASE)
ISO_DATE = re.compile(r"\b(\d{4})\s*[-/.]\s*(\d{1,2})\s*[-/.]\s*(\d{1,2})\b")
DAY_FIRST_DATE = re.compile(r"\b(\d{1,2})\s*[-/.]\s*(\d{1,2})\s*[-/.]\s*(\d{4})\b")
MONTH_NAMES = "january february march april may june july august september october november december".split()
WRITTEN_DATE = re.compile(
    r"\b(\d{1,2})(?:st|nd|rd|th)?[\s-]+([a-z]{3,9})[,\s-]+(\d{4})\b", re.IGNORECASE
)


@asynccontextmanager
async def lifespan(app: FastAPI):
    risk_model()
    yield


app = FastAPI(title="NIC Application AI Services", lifespan=lifespan)


class Extraction(BaseModel):
    fullName: str
    dateOfBirth: str
    address: str
    oldNicNumber: str
    rawText: str
    confidence: float


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/fraud/score", response_model=RiskResult)
def fraud_score(signals: RiskSignals):
    return score_application(signals)


@lru_cache(maxsize=1)
def reader():
    from easyocr import Reader

    return Reader(["en"], gpu=False, download_enabled=False)


def render_images(data, content_type):
    if content_type == "application/pdf":
        with pdfium.PdfDocument(data) as document:
            for index in range(min(len(document), MAX_PDF_PAGES)):
                with closing(document[index]) as page:
                    width, height = page.get_size()
                    if not all(math.isfinite(value) and value > 0 for value in (width, height)):
                        raise ValueError("Invalid page dimensions")
                    scale = min(3, MAX_SIDE / max(width, height))
                    with closing(page.render(scale=scale)) as bitmap:
                        yield bitmap.to_pil().convert("RGB")
        return

    with open_image(data, content_type, MAX_SIDE) as image:
        yield image


def open_image(data, content_type, max_side, *, opaque_only=False):
    with Image.open(BytesIO(data)) as image:
        if image.format != IMAGE_FORMATS[content_type] or image.width * image.height > MAX_IMAGE_PIXELS:
            raise ValueError("Unsupported image format or dimensions")
        with ImageOps.exif_transpose(image) as oriented:
            oriented.thumbnail((max_side, max_side))
            if opaque_only:
                with oriented.convert("RGBA") as rgba, Image.new("RGBA", rgba.size, "#555555") as background:
                    with Image.alpha_composite(background, rgba) as flattened:
                        return flattened.convert("RGB")
            return oriented.convert("RGB")


def recognize_lines(image, ocr):
    encoded = BytesIO()
    image.save(encoded, format="PNG")
    boxes = []
    scores = []
    for coordinates, text, confidence in ocr.readtext(encoded.getvalue()):
        text = text.strip()
        if text:
            xs, ys = zip(*coordinates)
            center_y = (min(ys) + max(ys)) / 2
            boxes.append((center_y, min(xs), max(ys) - min(ys), text))
            if math.isfinite(confidence):
                scores.append(float(confidence))

    rows = []
    for y, x, height, text in sorted(boxes):
        if not rows or abs(y - rows[-1][0]) > max(3, min(height, rows[-1][1]) * 0.5):
            rows.append((y, height, []))
        rows[-1][2].append((x, text))
    return [" ".join(text for _, text in sorted(row)) for _, _, row in rows], scores


def field_value(lines, key, max_lines=1):
    pattern = FIELD_PATTERNS[key]
    for index, line in enumerate(lines):
        match = pattern.match(line)
        if not match:
            continue
        value = re.sub(r"^\([^)]*\)", "", match.group(1).strip()).strip(" :.-")
        if value and NEXT_FIELD.match(value):
            continue
        parts = [value] if value else []
        for following in lines[index + 1:index + max_lines + 1]:
            if len(parts) >= max_lines or not following or NEXT_FIELD.match(following):
                break
            parts.append(following)
        if parts:
            return ", ".join(parts)
    return ""


def parse_date(text):
    if match := ISO_DATE.search(text):
        year, month, day = map(int, match.groups())
    elif match := DAY_FIRST_DATE.search(text):
        day, month, year = map(int, match.groups())
    elif match := WRITTEN_DATE.search(text):
        day, month_name, year = match.groups()
        months = [index for index, name in enumerate(MONTH_NAMES, 1)
                  if month_name.lower() in (name, name[:3])]
        if not months:
            return ""
        day, month, year = int(day), months[0], int(year)
    else:
        return ""

    try:
        birthday = date(year, month, day)
        return birthday.isoformat() if date(1900, 1, 1) <= birthday <= date.today() else ""
    except ValueError:
        return ""


def parse_fields(raw_text):
    lines = [NUMBERED_LABEL.sub("", line.strip()) for line in raw_text.splitlines()]
    name = field_value(lines, "fullName")
    if not any(char.isalpha() for char in name) or len(name) > 200:
        name = ""

    # A 12-digit number can also identify a birth registration. Prefer a labelled NIC number.
    nic = NIC_NUMBER.search(field_value(lines, "oldNicNumber"))
    if not nic and re.search(r"\bnational identity card\b", raw_text, re.IGNORECASE):
        candidates = {re.sub(r"\s+", "", match.group()).upper() for match in NIC_NUMBER.finditer(raw_text)}
        nic_number = next(iter(candidates)) if len(candidates) == 1 else ""
    else:
        nic_number = re.sub(r"\s+", "", nic.group()).upper() if nic else ""

    return {
        "fullName": name,
        "dateOfBirth": parse_date(field_value(lines, "dateOfBirth")),
        "address": field_value(lines, "address", max_lines=3)[:400],
        "oldNicNumber": nic_number,
    }


@app.post("/ocr/extract", response_model=Extraction)
def extract(response: Response, file: UploadFile = File(...)):
    content_type = file.content_type
    if content_type not in IMAGE_FORMATS and content_type != "application/pdf":
        raise HTTPException(415, "Upload a PDF, JPG, or PNG document.")
    data = file.file.read(MAX_BYTES + 1)
    if not data:
        raise HTTPException(400, "Upload a document to scan.")
    if len(data) > MAX_BYTES:
        raise HTTPException(413, "The document must be 5 MB or smaller.")

    lines, scores = [], []
    with OCR_LOCK:
        images = render_images(data, content_type)
        with closing(images):
            while True:
                try:
                    image = next(images)
                except StopIteration:
                    break
                except (UnidentifiedImageError, Image.DecompressionBombError, pdfium.PdfiumError, OSError, ValueError):
                    raise HTTPException(422, "The document could not be opened.") from None
                with image:
                    try:
                        engine = reader()
                    except (ImportError, OSError, RuntimeError):
                        raise HTTPException(503, "The OCR model is unavailable.") from None
                    page_lines, page_scores = recognize_lines(image, engine)
                lines.extend(page_lines)
                lines.append("")
                scores.extend(page_scores)

    raw_text = "\n".join(lines).strip()
    response.headers["Cache-Control"] = "no-store"
    return Extraction(
        **parse_fields(raw_text), rawText=raw_text,
        confidence=round(max(0.0, min(1.0, mean(scores))), 4) if scores else 0.0,
    )


@app.post("/photo/validate", response_model=PhotoValidation)
def validate_photo(response: Response, file: UploadFile = File(...)):
    content_type = file.content_type
    if content_type not in IMAGE_FORMATS:
        raise HTTPException(415, "Upload a JPG or PNG photo.")
    data = file.file.read(MAX_BYTES + 1)
    if not data:
        raise HTTPException(400, "Upload a photo to check.")
    if len(data) > MAX_BYTES:
        raise HTTPException(413, "The photo must be 5 MB or smaller.")

    try:
        image = open_image(data, content_type, 960, opaque_only=True)
    except (Image.DecompressionBombError, OSError, ValueError):
        raise HTTPException(422, "The photo could not be opened. Try a clear JPG or PNG.") from None
    with image:
        result = validate_photo_image(image)
    response.headers["Cache-Control"] = "no-store"
    return result
