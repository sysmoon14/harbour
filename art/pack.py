"""Crops the drawn layers to what is on them and saves them small, one process to a drawing. Called by draw.js."""
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
from PIL import Image

tmp, out = Path(sys.argv[1]), Path(sys.argv[2])


def pack(entry):
    name, when = entry.split()
    back, friend, front = (Image.open(tmp / f"{name}-{part}.png") for part in ("back", "friend", "front"))
    l, t, r, b = friend.convert("RGBA").getchannel("A").getbbox()
    # Room for smooth edges when it tilts.
    l, t, r, b = max(0, l - 2), max(0, t - 2), min(1920, r + 2), min(1080, b + 2)
    back.convert("RGB").save(out / f"{name}.webp", lossless=True, quality=100, method=6)
    friend.crop((l, t, r, b)).save(out / f"{name}-friend.webp", lossless=True, quality=100, method=6)
    # Only the part the character could be seen through.
    wide = (max(0, l - 30), max(0, t - 30), min(1920, r + 30), min(1080, b + 30))
    cover = front.convert("RGBA").crop(wide)
    box = cover.getchannel("A").getbbox()
    where = "- -"
    if box:
        cover.crop(box).save(out / f"{name}-front.webp", lossless=True, quality=100, method=6)
        where = f"{wide[0] + box[0]} {wide[1] + box[1]}"
    return f"{name} {when} {l} {t} {where}"


if __name__ == "__main__":
    with ProcessPoolExecutor() as pool:
        lines = list(pool.map(pack, sys.argv[3:]))
    (out / "list.txt").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
