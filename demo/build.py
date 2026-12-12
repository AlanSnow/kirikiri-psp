"""Rebuild KRKR XR DEMO. Only the single-segment raw XP3 subset used here."""
import argparse
import hashlib
import os
from pathlib import Path
import struct
import tempfile
import zlib

HERE = Path(__file__).resolve().parent
BUNDLE = HERE.parent / "app/src/main/assets/demos/krkr-xr/data.xp3"
MAGIC = b"XP3\r\n \n\x1a\x8bg\x01"
PICTURES = ("again.png bamboo.jpg choice.png exit.png explain.png gallery.png "
            "highfive.jpg home.png load.png main.png message.png overwrite.png "
            "panda.png praise.png save.png settings.png title.jpg viewer.png wave.png").split()
FILES = sorted(PICTURES + ["startup.tjs", "license.txt"])


def require(condition, message):
    if not condition:
        raise ValueError(message)


def block(tag, blob):
    return struct.pack("<4sQ", tag, len(blob)) + blob


def pack(files):
    body = bytearray(MAGIC + b"\0" * 8)
    index = bytearray()
    for name in FILES:
        data = files[name]
        n = len(data)
        info = struct.pack("<IQQH", 0, n, n, len(name)) + name.encode("utf-16-le")
        segment = struct.pack("<IQQQ", 0, len(body), n, n)
        checksum = struct.pack("<I", zlib.adler32(data))
        index += block(b"File", block(b"info", info) + block(b"segm", segment)
                       + block(b"adlr", checksum))
        body += data
    struct.pack_into("<Q", body, len(MAGIC), len(body))
    return bytes(body + struct.pack("<BQ", 0, len(index)) + index)


def blocks(blob):
    offset = 0
    while offset < len(blob):
        tag, n = struct.unpack_from("<4sQ", blob, offset)
        offset += 12
        require(n <= len(blob) - offset, "Truncated XP3 chunk")
        yield tag, blob[offset:offset+n]
        offset += n


def unpack(raw):
    require(raw.startswith(MAGIC), "Invalid XP3 signature")
    pos, = struct.unpack_from("<Q", raw, len(MAGIC))
    flag, n = struct.unpack_from("<BQ", raw, pos)
    require(flag == 0 and pos + 9 + n == len(raw), "Unsupported XP3 index")
    files = {}
    cursor = len(MAGIC) + 8
    for tag, entry in blocks(raw[pos+9:]):
        require(tag == b"File", "Bad XP3 entry")
        fields = dict(blocks(entry))
        info = fields[b"info"]
        flags, size, stored, nch = struct.unpack_from("<IQQH", info)
        name = info[22:].decode("utf-16-le")
        require(name in FILES and name not in files and len(name) == nch, "Unexpected entry")
        method, start, plain, packed = struct.unpack("<IQQQ", fields[b"segm"])
        require(flags == method == 0 and size == stored == plain == packed > 0 and
                start == cursor and start + size <= pos, "Invalid segment " + name)
        blob = raw[start:start+size]
        require(fields[b"adlr"] == struct.pack("<I", zlib.adler32(blob)), "Bad checksum " + name)
        if name.endswith(".png"):
            require(blob.startswith(b"\x89PNG\r\n\x1a\n"), "Invalid PNG " + name)
        elif name.endswith(".jpg"):
            require(blob.startswith(b"\xff\xd8") and blob.endswith(b"\xff\xd9"), "Invalid JPEG " + name)
        files[name] = blob
        cursor += size
    require(cursor == pos and sorted(files) == FILES, "Incomplete archive")
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--art", type=Path, help="directory with all exported PNGs and JPEGs")
    parser.add_argument("--output", type=Path, default=HERE / "out/data.xp3")
    parser.add_argument("--extract", type=Path, help="export the art to a new directory")
    parser.add_argument("--verify", action="store_true", help="compare sources and bundled XP3")
    args = parser.parse_args()
    if args.art:
        files = {name: (args.art / name).read_bytes() for name in PICTURES}
    else:
        files = unpack(BUNDLE.read_bytes())
    if args.extract:
        args.extract.mkdir(parents=True, exist_ok=False)
        for name in PICTURES:
            (args.extract / name).write_bytes(files[name])
    # BOM for the TJS loader. Rebuilding on Windows or Linux produces identical bytes.
    script = (HERE / "startup.tjs").read_text(encoding="utf-8-sig")
    files["startup.tjs"] = script.encode("utf-8-sig")
    notice = ("KRKR XR DEMO\n"
              "The MIT license below applies to the script, not the illustrations.\n"
              "Character, scenery and event illustrations created for this demo using OpenAI image generation.\n\n")
    files["license.txt"] = (notice + (HERE.parent / "LICENSE").read_text(encoding="utf-8")).encode("utf-8")
    raw = pack(files)
    require(unpack(raw) == files, "XP3 round trip failed")
    if args.verify:
        require(BUNDLE.read_bytes() == raw, "Bundled XP3 differs from sources")
    elif not args.extract:
        output = args.output
        output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=output.parent, delete=False) as f:
            tmp = Path(f.name)
            f.write(raw)
        try:
            os.replace(tmp, output)
        finally:
            tmp.unlink(missing_ok=True)
    print(len(files), "files,", len(raw), "bytes, SHA-256", hashlib.sha256(raw).hexdigest())


if __name__ == "__main__":
    main()
