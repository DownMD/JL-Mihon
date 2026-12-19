from pathlib import Path
from PIL import Image, ImageDraw
import math
import statistics

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "docs" / "branding" / "jl_mihon_logo_source.png"
RES = ROOT / "app" / "src" / "main" / "res"

im = Image.open(SRC).convert("RGBA")
w, h = im.size
px = im.load()

# 1. Sample deep navy background inside the badge
sample_pts = [
    (int(w * 0.30), int(h * 0.28)),
    (int(w * 0.70), int(h * 0.28)),
    (int(w * 0.30), int(h * 0.72)),
    (int(w * 0.70), int(h * 0.72)),
    (int(w * 0.50), int(h * 0.26)),
    (int(w * 0.26), int(h * 0.50)),
    (int(w * 0.74), int(h * 0.50)),
]
bg_samples = [px[x, y][:3] for x, y in sample_pts]
bg_r = int(statistics.median(c[0] for c in bg_samples))
bg_g = int(statistics.median(c[1] for c in bg_samples))
bg_b = int(statistics.median(c[2] for c in bg_samples))
NAVY_HEX = f"#{bg_r:02X}{bg_g:02X}{bg_b:02X}"
NAVY_RGB = (bg_r, bg_g, bg_b)

# Sample coral & cream inside central artwork region
coral_samples = []
cream_samples = []
for y in range(int(h * 0.27), int(h * 0.72)):
    for x in range(int(w * 0.27), int(w * 0.73)):
        r, g, b, _ = px[x, y]
        if r > 180 and g < 120 and b < 120:
            coral_samples.append((r, g, b))
        elif r > 230 and g > 220 and b > 205:
            cream_samples.append((r, g, b))

coral_rgb = tuple(int(statistics.median(c[i] for c in coral_samples)) for i in range(3)) if coral_samples else (240, 84, 84)
cream_rgb = tuple(int(statistics.median(c[i] for c in cream_samples)) for i in range(3)) if cream_samples else (246, 241, 232)
CORAL_HEX = f"#{coral_rgb[0]:02X}{coral_rgb[1]:02X}{coral_rgb[2]:02X}"
CREAM_HEX = f"#{cream_rgb[0]:02X}{cream_rgb[1]:02X}{cream_rgb[2]:02X}"

print(f"Source size: {w}x{h}")
print(f"Sampled Navy BG:  {NAVY_HEX} {NAVY_RGB}")
print(f"Sampled Coral:    {CORAL_HEX} {coral_rgb}")
print(f"Sampled Cream:    {CREAM_HEX} {cream_rgb}")

# 2. Extract centered foreground artwork cleanly (crop strictly inside the inner badge border)
# The inner border is roughly around 23%-77%; artwork itself is well inside 27%-73%.
x0, y0 = int(w * 0.265), int(h * 0.265)
x1, y1 = int(w * 0.735), int(h * 0.735)
crop = im.crop((x0, y0, x1, y1))
cw, ch = crop.size
cpx = crop.load()

# Remove navy background with smooth alpha matte based on color distance from navy
fg = Image.new("RGBA", (cw, ch), (0, 0, 0, 0))
fpx = fg.load()
for y in range(ch):
    for x in range(cw):
        r, g, b, _ = cpx[x, y]
        dist = math.sqrt((r - bg_r) ** 2 + (g - bg_g) ** 2 + (b - bg_b) ** 2)
        if dist < 24:
            # Pure background
            continue
        elif dist < 58:
            # Anti-aliased edge: smooth alpha ramp + slight de-halo
            t = (dist - 24) / (58 - 24)
            alpha = int(max(0, min(255, t * 255)))
            fpx[x, y] = (r, g, b, alpha)
        else:
            fpx[x, y] = (r, g, b, 255)

# Tightly crop to non-transparent bounding box
bbox = fg.getbbox()
if bbox:
    fg = fg.crop(bbox)
print(f"Extracted foreground artwork bbox size: {fg.size}")

# Helper to place fg centered inside a square canvas at target occupancy fraction
def make_centered_canvas(art: Image.Image, canvas_size: int, max_fraction: float, bg_rgba=(0, 0, 0, 0)) -> Image.Image:
    canvas = Image.new("RGBA", (canvas_size, canvas_size), bg_rgba)
    aw, ah = art.size
    target = int(round(canvas_size * max_fraction))
    scale = target / max(aw, ah)
    nw, nh = max(1, int(round(aw * scale))), max(1, int(round(ah * scale)))
    resized = art.resize((nw, nh), Image.Resampling.LANCZOS)
    ox = (canvas_size - nw) // 2
    oy = (canvas_size - nh) // 2
    canvas.alpha_composite(resized, (ox, oy))
    return canvas

# 3. Generate adaptive icon foreground mipmaps (108dp canvas, 66dp safe zone -> ~56% max_fraction)
mipmap_fg_sizes = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}
for folder, size in mipmap_fg_sizes.items():
    out = make_centered_canvas(fg, size, max_fraction=0.56, bg_rgba=(0, 0, 0, 0))
    out.save(RES / folder / "ic_launcher_foreground.webp", "WEBP", quality=95, method=6)

# 4. Generate legacy square-rounded and round mipmaps
mipmap_legacy_sizes = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}
for folder, size in mipmap_legacy_sizes.items():
    base = make_centered_canvas(fg, size, max_fraction=0.68, bg_rgba=(*NAVY_RGB, 255))
    # Legacy rounded square mask
    mask_sq = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(mask_sq)
    radius = int(size * 0.22)
    d.rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
    legacy = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    legacy.paste(base, (0, 0), mask_sq)
    legacy.save(RES / folder / "ic_launcher.webp", "WEBP", quality=95, method=6)

    # Round mask
    mask_rd = Image.new("L", (size, size), 0)
    d2 = ImageDraw.Draw(mask_rd)
    d2.ellipse([0, 0, size - 1, size - 1], fill=255)
    rnd = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    rnd.paste(base, (0, 0), mask_rd)
    rnd.save(RES / folder / "ic_launcher_round.webp", "WEBP", quality=95, method=6)

# 5. Generate drawable-nodpi high-res foreground & monochrome icons
nodpi = RES / "drawable-nodpi"
nodpi.mkdir(parents=True, exist_ok=True)
fg_hi = make_centered_canvas(fg, 512, max_fraction=0.80, bg_rgba=(0, 0, 0, 0))
fg_hi.save(nodpi / "ic_jl_mihon_foreground.png", "PNG")

# Monochrome icon (white silhouette preserving alpha) for Android 13+ themed icons
mono_art = Image.new("RGBA", fg.size, (255, 255, 255, 0))
fg_alpha = fg.split()[3]
mono_art.putalpha(fg_alpha)
mono_out = make_centered_canvas(mono_art, 432, max_fraction=0.56, bg_rgba=(0, 0, 0, 0))
mono_out.save(nodpi / "ic_jl_mihon_monochrome.png", "PNG")

# 6. Play Store icon (512x512, full bleed navy + centered artwork)
play = make_centered_canvas(fg, 512, max_fraction=0.68, bg_rgba=(*NAVY_RGB, 255))
play.save(ROOT / "app" / "src" / "main" / "ic_launcher-playstore.png", "PNG")

print("All launcher, splash, monochrome, and Play Store icon assets generated successfully!")
