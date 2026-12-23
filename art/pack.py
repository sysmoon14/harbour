"""Saves the drawn scenes small, one process to a drawing, and lists them. Called by draw.js."""
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
from PIL import Image

tmp, out = Path(sys.argv[1]), Path(sys.argv[2])


def pack(entry):
    name = entry.split()[0]
    Image.open(tmp / f"{name}.png").convert("RGB").save(out / f"{name}.webp", quality=90, method=6)
    return f"{entry} {(out / f'{name}.webp').stat().st_size // 1024} KB"


if __name__ == "__main__":
    with ProcessPoolExecutor() as pool:
        print("\n".join(pool.map(pack, sys.argv[3:])))
    (out / "list.txt").write_text("\n".join(sys.argv[3:]) + "\n")
