"""
Səsi mətnə çevirən daxili servis (Whisper, Azərbaycan dili).

- Model: Zarifamsyv/whisper-az-ft-v6, CTranslate2 int8 formatına çevrilmiş (bax: convert_model.py).
  Qovluq konteynerə /models/whisper-az kimi qoşulur (docker-compose.yml).
- Yalnız daxili Docker şəbəkəsində işləyir (port internetə açılmır). Backend X-Stt-Key başlığı ilə müraciət edir.
- Eyni anda bir tanıma: kiçik serverdə yaddaş və CPU üçün təhlükəsizdir, növbə qısa olur.
"""
import io
import logging
import os
import threading
import time
from contextlib import asynccontextmanager

from fastapi import FastAPI, File, Header, HTTPException, UploadFile

log = logging.getLogger("stt")
logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")

MODEL_DIR = os.getenv("STT_MODEL_DIR", "/models/whisper-az")
LANGUAGE = os.getenv("STT_LANGUAGE", "az")
THREADS = int(os.getenv("STT_THREADS", "2"))
API_KEY = os.getenv("STT_KEY", "")
MAX_BYTES = int(os.getenv("STT_MAX_BYTES", str(5 * 1024 * 1024)))
MAX_SECONDS = float(os.getenv("STT_MAX_SECONDS", "120"))
# Domen sözləri: model şəhər adlarını və yükdaşıma terminlərini daha düzgün yazsın (istəyə bağlı)
PROMPT = os.getenv("STT_PROMPT",
                   "Yükdaşıma sifarişi. Mənə altı ton üzüm daşımaq lazımdır. Sabah saat yeddidə, on beş ton un, "
                   "iyirmi ton sement. Bakıdan Gəncəyə, Şəkiyə, Qəbələyə, Sumqayıta, Lənkərana, Sabirabada. Maşın, fura, yük.")

_model = None
_lock = threading.Lock()


def model():
    global _model
    if _model is None:
        from faster_whisper import WhisperModel
        t = time.time()
        _model = WhisperModel(MODEL_DIR, device="cpu", compute_type="int8", cpu_threads=THREADS, num_workers=1)
        log.info("Model yükləndi: %s (%.1f san)", MODEL_DIR, time.time() - t)
    return _model


@asynccontextmanager
async def lifespan(_app):
    # İlk istifadəçi gözləməsin: model konteyner açılanda yüklənir
    try:
        model()
    except Exception as e:  # model qovluğu yoxdursa servis yenə açılır, /health xəbər verir
        log.error("Model yüklənmədi: %s", e)
    yield


app = FastAPI(title="freight-stt", docs_url=None, redoc_url=None, lifespan=lifespan)


@app.get("/health")
def health():
    return {"ok": _model is not None, "model": MODEL_DIR}


@app.post("/transcribe")
async def transcribe(audio: UploadFile = File(...), x_stt_key: str = Header(default="")):
    if API_KEY and x_stt_key != API_KEY:
        raise HTTPException(401, "açar səhvdir")
    data = await audio.read(MAX_BYTES + 1)
    if not data:
        raise HTTPException(400, "Səs faylı boşdur")
    if len(data) > MAX_BYTES:
        raise HTTPException(413, "Səs faylı çox böyükdür")
    try:
        m = model()
    except Exception:
        raise HTTPException(503, "Səs tanıma modeli hazır deyil")

    t = time.time()
    with _lock:
        try:
            segments, info = m.transcribe(
                io.BytesIO(data),
                language=LANGUAGE or None,
                task="transcribe",
                beam_size=5,
                vad_filter=True,                      # sükutu kəsir: daha sürətli, "xəyali" mətn azalır
                condition_on_previous_text=False,     # uzun səsdə təkrarlanan cümlələrin qarşısını alır
                initial_prompt=PROMPT or None,
            )
            if info.duration > MAX_SECONDS:
                raise HTTPException(413, f"Səs {int(MAX_SECONDS)} saniyədən uzundur")
            text = " ".join(s.text.strip() for s in segments).strip()
        except HTTPException:
            raise
        except Exception as e:
            log.warning("Tanıma alınmadı: %s", e)
            raise HTTPException(422, "Səs faylı oxunmadı")
    took = time.time() - t
    log.info("Tanındı: %.1f san səs, %.1f san emal, %d simvol", info.duration, took, len(text))
    return {"text": text, "duration": round(info.duration, 1), "seconds": round(took, 1)}
