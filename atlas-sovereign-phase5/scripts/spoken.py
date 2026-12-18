"""Generate pre-rendered offline responses and separate synthetic test fixtures."""
from pathlib import Path
import sys
import wave
import subprocess
import tempfile
from piper import PiperVoice
import numpy as np

voice = PiperVoice.load("third_party/urdu.onnx")
root = Path("app/src/main/assets")
scratch = tempfile.TemporaryDirectory()
wav = Path(scratch.name) / "speech.wav"

def render(text, language, output, pad=False):
    output.parent.mkdir(exist_ok=True, parents=True)
    if language == "ur":
        with wave.open(str(wav), "wb") as stream:
            voice.synthesize_wav(text, stream)
    else:
        subprocess.run(["espeak-ng","-s","145","-v","en-us","-w",str(wav),text],check=True)
    args=["sox","-G",str(wav),"-r","16000","-c","1","-b","16","-e","signed-integer","-t","raw",str(output)]
    if pad:
        args+=["pad","0.3","0.8"]
    subprocess.run(args,check=True)
    sample=np.fromfile(str(output),dtype="<i2")
    assert len(sample)>1200 and np.max(np.abs(sample.astype(np.int32)))>100, str(output)

if "--fixtures" in sys.argv:
    for name, text in [("time","ابھی کیا وقت ہے"),("camera","کیمرہ کھولو"),("power","میری بیٹری کتنی ہے"),("hello","آپ کیسے ہیں")]:
        render(text,"ur",Path("/tmp/ur-"+name+".pcm"),True)
else:
    prompts=[line.split("\t") for line in (root/"responses.tsv").read_text().splitlines() if line]
    for i in range(101):
        prompts.append(("n"+str(i),str(i),str(i)))
    for key,en,ur in prompts:
        for lang,words in [("ur",ur),("en",en)]:
            render(words,lang,root/"spoken"/lang/(key+".pcm"))
    print("Verified bilingual prompt pairs",len(prompts))
