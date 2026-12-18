#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
assets=app/src/main/assets
mkdir -p "$assets/licenses"
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
curl -fsSL --retry 3 --retry-all-errors --max-time 420 'https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q8_0.gguf' -o "$tmp"
echo "5a1395716f7913741cc51d98581b9b1228d80987a9f7d3664106742eb06bba83  $tmp" | sha256sum -c -
mv "$tmp" "$assets/starter.gguf"
printf '%s\n' 'SmolLM2-135M-Instruct, Hugging Face, Apache 2.0, https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct' 'GGUF Q8_0 quantization by bartowski, https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF' > "$assets/licenses/starter-NOTICE.txt"
