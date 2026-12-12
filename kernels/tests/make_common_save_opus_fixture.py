"""Generate copyright-free test files; use a dedicated output directory outside the APK."""
import argparse
import pathlib
import struct
import subprocess
import zlib

parser = argparse.ArgumentParser()
parser.add_argument("output", type=pathlib.Path)
parser.add_argument("--ffmpeg", default="ffmpeg")
args = parser.parse_args()
out = args.output
out.mkdir(parents=True, exist_ok=True)
tone = out / "tone.opus"
subprocess.run([args.ffmpeg, "-v", "error", "-y", "-f", "lavfi",
                "-i", "sine=frequency=440:sample_rate=48000:duration=0.25",
                "-ac", "2", "-c:a", "libopus", "-f", "opus", str(tone)], check=True)
for codec, mux, name in [("libvorbis", "ogg", "mislabeled_vorbis.opus"),
                         ("pcm_s16le", "wav", "mislabeled_wave.opus")]:
    subprocess.run([args.ffmpeg, "-v", "error", "-y", "-f", "lavfi",
                    "-i", "sine=frequency=440:sample_rate=48000:duration=0.25",
                    "-ac", "2", "-c:a", codec, "-f", mux, str(out / name)], check=True)
for codec, name in [("libopus", "iso_opus.opus"), ("aac", "iso_aac.opus")]:
    subprocess.run([args.ffmpeg, "-v", "error", "-y", "-f", "lavfi",
                    "-i", "sine=frequency=440:sample_rate=48000:duration=0.75",
                    "-ac", "2", "-c:a", codec, "-movflags", "+faststart", "-f", "mp4",
                    str(out / name)], check=True)
pcm = tone.read_bytes()
packed = zlib.compress(pcm)
name = "PACKED.opus".encode("utf-16-le")
header = bytes.fromhex("5850330d0a200a1a8b6701")

def chunk(tag, body):
    return struct.pack("<4sQ", tag, len(body)) + body

info = chunk(b"info", struct.pack("<IQQH", 0, len(pcm), len(packed), len(name) // 2) + name)
segm = chunk(b"segm", struct.pack("<IQQQ", 1, 19, len(pcm), len(packed)))
adlr = chunk(b"adlr", struct.pack("<I", zlib.adler32(pcm) & 0xffffffff))
index = chunk(b"File", info + segm + adlr)
compressed_index = zlib.compress(index)
archive = (header + struct.pack("<Q", 19 + len(packed)) + packed + b"\x01" +
           struct.pack("<QQ", len(compressed_index), len(index)) + compressed_index)
(out / "tone.xp3").write_bytes(archive)
(out / "bad.opus").write_bytes(b"not an Ogg Opus stream")
print(f"Generated synthetic fixtures in {out}")
