#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p third_party
expected=4762ad7316dcdec20016ab5985fb46a27902204d
if [ ! -d third_party/llama.cpp/.git ]; then
  git clone --depth 1 --branch b6000 https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
fi
actual="$(git -C third_party/llama.cpp rev-parse HEAD)"
test "$actual" = "$expected"
mkdir -p app/src/main/assets/licenses
cp third_party/llama.cpp/LICENSE app/src/main/assets/licenses/llama.cpp-LICENSE.txt
echo "llama.cpp pinned commit: $actual"
