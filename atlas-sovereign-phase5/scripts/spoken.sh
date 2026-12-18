#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p third_party app/src/main/assets/licenses
base=third_party/urdu.onnx
url='https://huggingface.co/IhorShevchuk/piper-voice-ur-fasih/resolve/main/ur_PK-fasih-medium-model.onnx'
if [ ! -f "$base" ]; then curl --retry 3 --fail -sSL "$url" -o "$base"; fi
if [ ! -f "$base.json" ]; then curl --retry 3 --fail -sSL "$url.json" -o "$base.json"; fi
echo "dd90575d8729222b1a90b3fc7137118588f7e3c89c41e4b88dfc8e4194313522  $base" | sha256sum -c -
echo "eaa99765830d11d97978837e6aaa58ff387e1e61a4b66c88a27f037c252788aa  $base.json" | sha256sum -c -
python3 -m venv third_party/synthesis
third_party/synthesis/bin/pip install --quiet piper-tts==1.3.0
third_party/synthesis/bin/python scripts/spoken.py "$@"
printf '%s\n' 'Offline command audio synthesized with eSpeak NG (English) and Piper (Urdu).' \
  'Urdu voice by IhorShevchuk · MIT · https://huggingface.co/IhorShevchuk/piper-voice-ur-fasih' \
  'The synthesis tools and Piper model are build-time dependencies only.' > app/src/main/assets/licenses/audio-NOTICE.txt
