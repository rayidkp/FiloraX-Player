"""Generate local, credential-free manifests and fragments for emulator tests."""
import pathlib
import re
import subprocess
import sys
import xml.etree.ElementTree as et

root = pathlib.Path(sys.argv[1])
dash = root / "dash"
dash.mkdir(exist_ok=True, parents=True)
smooth = root / "smooth.ism"
base = [
    "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
    "-f", "lavfi", "-i", "color=c=blue:s=160x90:r=12",
    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
    "-t", "9", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
    "-profile:v", "baseline", "-g", "24", "-keyint_min", "24", "-sc_threshold", "0",
    "-b:v", "105k", "-c:a", "aac", "-b:a", "48k",
]
subprocess.run(base + [
    "-seg_duration", "2", "-init_seg_name", "init-$RepresentationID$.m4s",
    "-media_seg_name", "chunk-$RepresentationID$-$Number$.m4s", "-f", "dash",
    str(dash / "fixture.mpd"),
], check=True)
subprocess.run(base + ["-f", "smoothstreaming", str(smooth)], check=True)
path = smooth / "Manifest"
manifest = et.parse(path)
for stream in manifest.getroot().findall("StreamIndex"):
    track = stream.attrib["Type"]
    ticks = sorted({
        int(re.fullmatch(r"Fragments\(" + track + r"=(\d+)\)", p.name).group(1))
        for p in smooth.glob("QualityLevels(*)/Fragments(" + track + "=*)")
    })
    chunks = stream.findall("c")
    assert len(ticks) == len(chunks) and ticks
    for chunk, tick in zip(chunks, ticks):
        chunk.set("t", str(tick))
manifest.write(path, encoding="utf-8", xml_declaration=True)
