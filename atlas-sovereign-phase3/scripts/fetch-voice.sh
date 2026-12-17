#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
assets=app/src/main/assets
mkdir -p "$assets/licenses"
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
name=vosk-model-small-en-us-0.15.zip
digest=30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498
for source in "https://alphacephei.com/vosk/models/$name" "https://huggingface.co/rhasspy/vosk-models/resolve/main/en/$name"; do
    if curl --fail -LsS --retry 2 --connect-timeout 15 --max-time 150 "$source" -o "$tmp" &&
       echo "$digest  $tmp" | sha256sum -c -; then break; fi
done
echo "$digest  $tmp" | sha256sum -c -
cp "$tmp" "$assets/atlas-voice.zip"
curl --fail -LsS --retry 3 https://www.apache.org/licenses/LICENSE-2.0.txt -o "$assets/licenses/Apache-2.0.txt"
printf '%s\n' 'Vosk Android, Alpha Cephei, Apache 2.0, https://github.com/alphacep/vosk-api' \
  'vosk-model-small-en-us-0.15, Alpha Cephei, Apache 2.0, https://alphacephei.com/vosk/models' \
  'JNA, Java Native Access, Apache 2.0 option, https://github.com/java-native-access/jna' > "$assets/licenses/voice-NOTICE.txt"
