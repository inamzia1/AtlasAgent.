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
base=third_party/english.onnx
url='https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_GB/northern_english_male/medium/en_GB-northern_english_male-medium.onnx'
if [ ! -f "$base" ]; then curl --retry 3 --fail -sSL "$url" -o "$base"; fi
if [ ! -f "$base.json" ]; then curl --retry 3 --fail -sSL "$url.json" -o "$base.json"; fi
echo "41199d55776c142c151e018cf77bea80ca5f01b7b834f81cd781df5b751bf2fb  $base" | sha256sum -c -
echo "0159d481609238e47e31114496d004b86d7b49d1f95a81adfb6e5ff758d99013  $base.json" | sha256sum -c -
python3 -m venv third_party/synthesis
third_party/synthesis/bin/pip install --quiet piper-tts==1.3.0
third_party/synthesis/bin/python scripts/spoken.py "$@"
printf '%s\n' 'Offline speech synthesized with Piper and resampled to 16 kHz mono.' \
  'English clips under CC BY-SA 4.0 https://creativecommons.org/licenses/by-sa/4.0/ from northern_english_male, Piper contributors, https://huggingface.co/rhasspy/piper-voices and OpenSLR 83 https://openslr.org/83/' \
  'Urdu voice by IhorShevchuk · MIT · https://huggingface.co/IhorShevchuk/piper-voice-ur-fasih' \
  'The synthesis tools and Piper model are build-time dependencies only.' > app/src/main/assets/licenses/audio-NOTICE.txt
