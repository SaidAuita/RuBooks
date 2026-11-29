from __future__ import annotations

import shutil
from pathlib import Path
from PIL import Image

SRC_COVERS = Path(r"c:\_CODE\Android\jabook\catalog\covers")
OUT_ROOT = Path(r"c:\_CODE\Android\RuBooks\test_data\webp_quality_test")
QUALITIES = [
    ("1_webp_q85", 85),
    ("2_webp_q70", 70),
    ("3_webp_q55", 55),
    ("4_webp_q35", 35),
    ("5_webp_q30", 30),
    ("6_webp_q25", 25),
    ("7_webp_q20", 20),
    ("8_webp_q15", 15),
    ("9_webp_q10", 10),
]


def pick_ten_covers() -> list[Path]:
    candidates = [
        p for p in SRC_COVERS.iterdir()
        if p.is_file()
        and p.suffix.lower() in (".jpg", ".jpeg", ".png")
        and 60_000 <= p.stat().st_size <= 900_000
    ]
    candidates.sort(key=lambda p: p.name)
    if len(candidates) <= 10:
        return candidates
    step = len(candidates) // 10
    return [candidates[i * step] for i in range(10)]


def main() -> None:
    orig_dir = OUT_ROOT / "0_originals"
    if orig_dir.exists() and any(orig_dir.iterdir()):
        picks = sorted(p for p in orig_dir.iterdir() if p.is_file())
    else:
        orig_dir.mkdir(parents=True, exist_ok=True)
        picks = []
        for p in pick_ten_covers():
            dst = orig_dir / p.name
            shutil.copy2(p, dst)
            picks.append(dst)

    orig_total = sum(p.stat().st_size for p in picks)
    print(f"Using exact {len(picks)} covers -> originals total: {orig_total / 1024:.1f} KB (avg {orig_total / len(picks) / 1024:.2f} KB)")

    print("\nResults (240 px, method=6):")
    for folder_name, q in QUALITIES:
        q_dir = OUT_ROOT / folder_name
        q_dir.mkdir(parents=True, exist_ok=True)
        total_bytes = 0
        for p in picks:
            out_file = q_dir / f"{p.stem}.webp"
            with Image.open(p) as img:
                if img.mode not in ("RGB", "RGBA"):
                    img = img.convert("RGB")
                img.thumbnail((240, 240), Image.Resampling.LANCZOS)
                img.save(out_file, "WEBP", quality=q, method=6)
            total_bytes += out_file.stat().st_size
        avg_kb = total_bytes / len(picks) / 1024
        proj_25k_mb = (total_bytes / len(picks)) * 25_000 / (1024 * 1024)
        proj_100k_mb = (total_bytes / len(picks)) * 100_000 / (1024 * 1024)
        print(
            f"  {folder_name} (q={q}): total={total_bytes / 1024:.1f} KB | "
            f"avg={avg_kb:.2f} KB | ~25k={proj_25k_mb:.1f} MB | ~100k={proj_100k_mb:.0f} MB"
        )


if __name__ == "__main__":
    main()
