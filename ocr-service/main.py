import os
import json
import logging
from typing import List, Optional

import cv2
import fitz  # PyMuPDF, used to render PDF pages to images
import numpy as np
from fastapi import FastAPI, UploadFile, File, HTTPException
from huggingface_hub import hf_hub_download
from ultralytics import YOLO
from paddleocr import PaddleOCR
from insightface.app import FaceAnalysis

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)
logging.getLogger("ultralytics").setLevel(logging.WARNING)

app = FastAPI(title="FinGuard Indian ID & Biometric KYC Service")
REPO_ID = "logasanjeev/indian-id-validator"


def load_config(config_path: str = "config.json") -> dict:
    if not os.path.exists(config_path):
        config_path = hf_hub_download(repo_id=REPO_ID, filename="config.json")
    with open(config_path, "r") as f:
        return json.load(f)


CONFIG = load_config()


def load_yolo_model(model_key: str) -> YOLO:
    model_path = CONFIG["models"][model_key]["path"]
    if not os.path.exists(model_path):
        model_path = hf_hub_download(repo_id=REPO_ID, filename=model_path)
    return YOLO(model_path)


# Load all required Hugging Face YOLO11 models once at boot
MODELS = {
    "Id_Classifier": load_yolo_model("Id_Classifier"),
    "Aadhaar": load_yolo_model("Aadhaar"),
    "Pan_Card": load_yolo_model("Pan_Card"),
    "Driving_License": load_yolo_model("Driving_License"),
}

OCR = PaddleOCR(use_angle_cls=True, lang="en", show_log=False)

FACE_APP = FaceAnalysis(name="buffalo_l", providers=["CPUExecutionProvider"])
FACE_APP.prepare(ctx_id=0, det_size=(640, 640))


def upscale_image(image: np.ndarray, scale: int = 2) -> np.ndarray:
    return cv2.resize(image, (image.shape[1] * scale, image.shape[0] * scale), interpolation=cv2.INTER_CUBIC)


def unblur_image(image: np.ndarray) -> np.ndarray:
    kernel = np.array([[0, -1, 0], [-1, 5, -1], [0, -1, 0]])
    return cv2.filter2D(image, -1, kernel)


def denoise_image(image: np.ndarray) -> np.ndarray:
    return cv2.fastNlMeansDenoisingColored(image, None, 10, 10, 7, 21)


def enhance_contrast(image: np.ndarray) -> np.ndarray:
    lab = cv2.cvtColor(image, cv2.COLOR_BGR2LAB)
    l, a, b = cv2.split(lab)
    clahe = cv2.createCLAHE(clipLimit=3.0, tileGridSize=(8, 8))
    l = clahe.apply(l)
    return cv2.cvtColor(cv2.merge((l, a, b)), cv2.COLOR_LAB2BGR)


def preprocess_crop(region_img: np.ndarray) -> np.ndarray:
    img = upscale_image(region_img, scale=2)
    img = unblur_image(img)
    img = denoise_image(img)
    img = enhance_contrast(img)
    return img


def decode_image(raw_bytes: bytes) -> np.ndarray:
    # PDF -> render the first page to an image
    if raw_bytes[:5] == b"%PDF-":
        try:
            with fitz.open(stream=raw_bytes, filetype="pdf") as pdf:
                if pdf.page_count == 0:
                    raise ValueError("PDF has no pages")
                pix = pdf[0].get_pixmap(matrix=fitz.Matrix(2, 2), alpha=False)
                arr = np.frombuffer(pix.samples, dtype=np.uint8).reshape(pix.height, pix.width, pix.n)
                return cv2.cvtColor(arr, cv2.COLOR_RGB2BGR)
        except Exception as e:
            raise ValueError(f"Could not read PDF: {e}")

    arr = np.frombuffer(raw_bytes, np.uint8)
    img = cv2.imdecode(arr, cv2.IMREAD_COLOR)
    if img is None:
        raise ValueError("Invalid or corrupted image file")
    return img


def get_face_embedding(img: np.ndarray) -> Optional[np.ndarray]:
    faces = FACE_APP.get(img)
    if not faces:
        return None
    largest = max(faces, key=lambda f: (f.bbox[2] - f.bbox[0]) * (f.bbox[3] - f.bbox[1]))
    return largest.normed_embedding


def process_single_document(image: np.ndarray, selfie_emb: np.ndarray, filename: str) -> dict:
    cls_results = MODELS["Id_Classifier"](image)
    doc_type = cls_results[0].names[cls_results[0].probs.top1]
    cls_conf = float(cls_results[0].probs.top1conf.item())

    model_name = CONFIG["doc_type_to_model"].get(doc_type)
    if not model_name or model_name not in MODELS:
        return {
            "filename": filename,
            "classified_as": doc_type,
            "model_family": None,
            "classification_confidence": round(cls_conf, 4),
            "fields": {},
            "face_similarity": None,
        }

    model = MODELS[model_name]
    class_names = CONFIG["models"][model_name]["classes"]
    results = model(image)
    h, w, _ = image.shape

    filtered_boxes = {}
    for result in results:
        if not result.boxes:
            continue
        for box in result.boxes:
            cls = int(box.cls[0].item())
            if cls >= len(class_names):
                continue
            conf = float(box.conf[0].item())
            if cls not in filtered_boxes or conf > filtered_boxes[cls]["conf"]:
                filtered_boxes[cls] = {
                    "conf": conf,
                    "xyxy": box.xyxy[0].tolist(),
                    "class_name": class_names[cls],
                }

    extracted_fields = {}
    for _, data in filtered_boxes.items():
        x_min, y_min, x_max, y_max = map(int, data["xyxy"])
        class_name = data["class_name"]
        x_min, y_min = max(0, x_min), max(0, y_min)
        x_max, y_max = min(w, x_max), min(h, y_max)

        region_img = image[y_min:y_max, x_min:x_max]
        if region_img.size == 0:
            continue

        region_img = preprocess_crop(region_img)
        region_h, region_w = region_img.shape[:2]

        black_canvas = np.ones((h, w, 3), dtype=np.uint8)
        center_x, center_y = w // 2, h // 2
        top_left_x = max(0, min(w - region_w, center_x - region_w // 2))
        top_left_y = max(0, min(h - region_h, center_y - region_h // 2))
        region_w = min(region_w, w - top_left_x)
        region_h = min(region_h, h - top_left_y)
        region_img = cv2.resize(region_img, (region_w, region_h))
        black_canvas[top_left_y:top_left_y + region_h, top_left_x:top_left_x + region_w] = region_img

        ocr_result = OCR.ocr(black_canvas, cls=True)
        if not ocr_result:
            continue

        words, confs = [], []
        for line in ocr_result:
            if not line:
                continue
            for word_info in line:
                if word_info and len(word_info) >= 2 and word_info[1]:
                    words.append(word_info[1][0])
                    confs.append(float(word_info[1][1]))

        if words:
            extracted_fields[class_name] = {
                "text": " ".join(words).strip(),
                "confidence": round(float(np.mean(confs)), 4),
            }

    # Try a face match on whatever image was uploaded; no portrait found -> None
    face_sim = None
    doc_emb = get_face_embedding(image)
    if doc_emb is not None:
        face_sim = round(float(np.dot(selfie_emb, doc_emb)), 4)

    return {
        "filename": filename,
        "classified_as": doc_type,
        "model_family": model_name,
        "classification_confidence": round(cls_conf, 4),
        "fields": extracted_fields,
        "face_similarity": face_sim,
    }


@app.post("/kyc/verify-bundle")
async def verify_kyc_bundle(
    documents: List[UploadFile] = File(...),
    selfie: UploadFile = File(...),
):
    try:
        selfie_img = decode_image(await selfie.read())
    except ValueError as e:
        raise HTTPException(status_code=400, detail=f"Invalid selfie image: {e}")

    selfie_emb = get_face_embedding(selfie_img)
    if selfie_emb is None:
        raise HTTPException(status_code=422, detail="No clear face detected in selfie")

    results = []
    for doc in documents:
        try:
            img = decode_image(await doc.read())
        except ValueError:
            raise HTTPException(
                status_code=400,
                detail=f"'{doc.filename}' could not be read. Upload a clear JPG, PNG or PDF.",
            )
        results.append(process_single_document(img, selfie_emb, doc.filename or "doc.jpg"))

    return {"selfie_detected": True, "documents": results}
