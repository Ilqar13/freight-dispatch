"""
Modeli bir dəfə CTranslate2 int8 formatına çevirir (öz kompüterinizdə, test üçün qurduğunuz venv-də).

  pip install ctranslate2
  python convert_model.py                      -> ./whisper-az qovluğu (~250 MB)

Sonra qovluğu serverə göndərin:
  scp -i C:\\keys\\freight-key.pem -r whisper-az ubuntu@<IP>:~/freight-dispatch/stt-model/
"""
import shutil
import sys
from pathlib import Path

import ctranslate2
from transformers import WhisperFeatureExtractor, WhisperTokenizerFast

SRC = sys.argv[1] if len(sys.argv) > 1 else "Zarifamsyv/whisper-az-ft-v6"
OUT = Path(sys.argv[2] if len(sys.argv) > 2 else "whisper-az")

if OUT.exists():
    shutil.rmtree(OUT)
print(f"Çevrilir: {SRC} -> {OUT} (int8)...")
ctranslate2.converters.TransformersConverter(SRC).convert(str(OUT), quantization="int8")
# faster-whisper tokenizer və səs parametrlərini model qovluğunda gözləyir
WhisperTokenizerFast.from_pretrained(SRC).save_pretrained(OUT)
WhisperFeatureExtractor.from_pretrained(SRC).save_pretrained(OUT)
size = sum(f.stat().st_size for f in OUT.rglob("*") if f.is_file()) / 1e6
print(f"Hazırdır: {OUT.resolve()} ({size:.0f} MB)")
print("Faylların siyahısı:", ", ".join(sorted(p.name for p in OUT.iterdir())))
