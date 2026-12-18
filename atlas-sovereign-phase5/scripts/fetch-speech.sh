#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
assets=app/src/main/assets
mkdir -p third_party "$assets/licenses"
if [ ! -d third_party/whisper.cpp/.git ]; then
  git clone --depth 1 --branch v1.7.6 https://github.com/ggml-org/whisper.cpp.git third_party/whisper.cpp
fi
test "$(git -C third_party/whisper.cpp rev-parse HEAD)" = "a8d002cfd879315632a579e73f0148d06959de36"
cp third_party/whisper.cpp/LICENSE "$assets/licenses/whisper.cpp-LICENSE.txt"
curl -fsSL --retry 3 https://raw.githubusercontent.com/openai/whisper/main/LICENSE -o "$assets/licenses/Whisper-LICENSE.txt"
sha=422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898
model="$assets/whisper-base-q5.bin"
if ! echo "$sha  $model" | sha256sum --check --status 2>/dev/null; then
  curl --fail -sSL --retry 3 --retry-all-errors --connect-timeout 30 --max-time 360 \
    https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin -o "$model"
fi
echo "$sha  $model" | sha256sum -c -
