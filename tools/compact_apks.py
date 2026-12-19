"""Produce unsigned, aligned single-ABI packages from the universal release before signing."""
import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import zipfile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("zipalign", type=Path)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.apk) as source, TemporaryDirectory() as tmp:
        for abi in ("arm64-v8a", "armeabi-v7a"):
            prefix = f"lib/{abi}/"
            if not any(name.startswith(prefix) for name in source.namelist()):
                raise ValueError(f"Missing native libraries for {abi}")
            raw = Path(tmp) / f"{abi}.apk"
            dest = args.out / f"OwnTV-Stability.{abi}.unsigned.apk"
            with zipfile.ZipFile(raw, "w") as target:
                for entry in source.infolist():
                    if entry.filename.startswith("lib/") and not entry.filename.startswith(prefix):
                        continue
                    payload = source.read(entry)
                    target.writestr(entry.filename, payload, compress_type=entry.compress_type, compresslevel=9)
            subprocess.run([args.zipalign, "-f", "-P", "16", "4", raw, dest], check=True)
            with zipfile.ZipFile(dest) as result:
                for name in result.namelist():
                    if source.read(name) != result.read(name):
                        raise ValueError(f"Changed payload in {name}")


if __name__ == "__main__":
    main()
