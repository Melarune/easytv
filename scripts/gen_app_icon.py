#!/usr/bin/env python3
"""生成「鲸影」全套品牌图标资源。

图标定稿素材：scripts/assets/app-icon/icon-candy-transparent-1024.png
（设计定稿包 icon-final/icon-candy-transparent-1024.png，透明圆角方形，1492x1492）。

覆盖所有承载 App 形象的位置：
  - 自适应图标三层：背景（柔化渐变）/ 前景（主图收进 72dp 可视区）/ 单色主题图标
  - 传统 mipmap 启动图标（128~512）与圆形图标（webp）
  - TV 横幅（5 档密度，320x180 dp 起，16:9 位图）
  - Play 商店图标 512、应用内 logo 600、启动页 3840x2160
  - 通知栏小图标（矢量 + 各密度位图）
  - 网页管理端 favicon.ico

用法:
  python scripts/gen_app_icon.py --preview    # 只输出预览到 build/icon-preview/
  python scripts/gen_app_icon.py              # 写入资源目录
"""

import argparse
import os
import time

from PIL import Image, ImageDraw, ImageFilter, ImageFont

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCE = "scripts/assets/app-icon/icon-candy-transparent-1024.png"
# TV 横幅定稿（设计包 icon-final/tv-banner-1280x720.png，其余密度由它降采样）
BANNER_SOURCE = "scripts/assets/app-icon/tv-banner-1280x720.png"
# 子集化后的 Noto Sans SC Bold，仅含「鲸影鯨」与 WHALEFALL 字母（约 4.5KB，OFL-1.1）。
# 重新生成（源字体为 Noto Sans SC Bold 官方 OTF）：
#   py -m fontTools.subset "NotoSansSC-Bold.otf" --text="鲸影鯨WHALEFALL " \
#     --layout-features= --desubroutinize --drop-tables+=GSUB,GPOS,GDEF,BASE \
#     -o scripts/assets/NotoSansSC-Bold-brandmark.otf
BRAND_FONT = "scripts/assets/NotoSansSC-Bold-brandmark.otf"
APP_NAME = "鲸影"
EN_NAME = "WHALEFALL"
MAIN_RES = "app/src/main/res"

# 启动页配色（深海军蓝，衬托粉蓝定稿图标）
SPLASH_TOP = (7, 12, 28)
SPLASH_BOTTOM = (15, 27, 58)

# 传统启动图标（沿用仓库既有的偏大尺寸规格：mdpi 128 起）
LAUNCHER_SIZES = [("mdpi", 128), ("hdpi", 192), ("xhdpi", 256),
                  ("xxhdpi", 384), ("xxxhdpi", 512)]
# TV 横幅：320x180 dp 的 1x~4x（位图分密度，避免启动器拉伸发糊）
BANNER_SIZES = [("mdpi", 320, 180), ("hdpi", 480, 270), ("xhdpi", 640, 360),
                ("xxhdpi", 960, 540), ("xxxhdpi", 1280, 720)]
# 通知小图标：24dp 基准，仓库里到 xxhdpi 为止
NOTIFY_SIZES = [("mdpi", 24), ("hdpi", 36), ("xhdpi", 48), ("xxhdpi", 72)]
FAVICON_SIZES = [16, 32, 48]
PLAY_STORE_PX = 512
LOGO_PX = 600
ADAPTIVE_CANVAS = 432             # 108dp @ xxxhdpi
ADAPTIVE_ICON_PX = 288            # 72dp 可视区
STARTUP_W, STARTUP_H = 3840, 2160

IO_RETRIES = 8


def _path(rel):
    return os.path.join(REPO, rel)


def load_source():
    im = Image.open(_path(SOURCE)).convert("RGBA")
    w, h = im.size
    if w != h:
        raise ValueError(f"图标源图必须为正方形: {w}x{h}")
    return im


def full_bleed(src):
    """把透明圆角外的四角用同行最近的不透明像素延展，得到满幅方形图。

    图标主体占满整幅画布（透明区只在四个圆角），按行向外复制边缘色即可
    得到与主图无缝衔接的满幅底图，用于圆形裁切、Play 图标和启动页。
    """
    w, h = src.size
    spx = src.load()
    out = Image.new("RGB", (w, h))
    opx = out.load()
    spans = []
    for y in range(h):
        first = last = None
        for x in range(w):
            if spx[x, y][3] >= 250:
                first = x
                break
        for x in range(w - 1, -1, -1):
            if spx[x, y][3] >= 250:
                last = x
                break
        spans.append([first, last])
    # 极端情况：整行透明，借用相邻行
    for y in range(h):
        if spans[y][0] is None:
            ny = y + 1 if y + 1 < h and spans[y + 1][0] is not None else max(0, y - 1)
            spans[y] = list(spans[ny])
    for y in range(h):
        first, last = spans[y]
        left = spx[first, y][:3]
        right = spx[last, y][:3]
        for x in range(w):
            if x < first:
                opx[x, y] = left
            elif x > last:
                opx[x, y] = right
            else:
                r, g, b, _a = spx[x, y]
                opx[x, y] = (r, g, b)
    return out


def resize(im, size):
    return im.resize((size, size), Image.LANCZOS)


def circle_mask(size, ss=4):
    big = size * ss
    mask = Image.new("L", (big, big), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, big - 1, big - 1], fill=255)
    return mask.resize((size, size), Image.LANCZOS)


def circle_icon(full, size):
    icon = resize(full, size).convert("RGBA")
    icon.putalpha(circle_mask(size))
    return icon


def bilinear_gradient(w, h, tl, tr, bl, br):
    gw, gh = 32, 32
    low = Image.new("RGB", (gw, gh))
    px = low.load()
    for y in range(gh):
        fy = y / (gh - 1)
        for x in range(gw):
            fx = x / (gw - 1)
            top = [tl[i] * (1 - fx) + tr[i] * fx for i in range(3)]
            bot = [bl[i] * (1 - fx) + br[i] * fx for i in range(3)]
            px[x, y] = tuple(int(round(top[i] * (1 - fy) + bot[i] * fy)) for i in range(3))
    return low.resize((w, h), Image.BICUBIC)


def fit_font(text, target_glyph_h):
    """按目标墨迹高度反查字号，返回 (font, bbox)。"""
    size = 100
    for _ in range(6):
        font = ImageFont.truetype(_path(BRAND_FONT), size)
        box = font.getbbox(text)
        gh = box[3] - box[1]
        if gh == target_glyph_h:
            break
        size = max(1, int(round(size * target_glyph_h / max(1, gh))))
    font = ImageFont.truetype(_path(BRAND_FONT), size)
    return font, font.getbbox(text)


# --- TV 横幅 ----------------------------------------------------------------

def render_banner(w, h):
    """TV 横幅：直接使用设计定稿图，按目标密度等比降采样。

    定稿为 1280x720（xxxhdpi），其余密度（960/640/480/320）由它等比降采样；
    输出为不透明 RGB PNG。
    """
    im = Image.open(_path(BANNER_SOURCE)).convert("RGB")
    if im.size != (w, h):
        im = im.resize((w, h), Image.LANCZOS)
    return im


# --- 启动页 -----------------------------------------------------------------

def _draw_tracked(draw, text, center_x, top_y, font, fill, tracking):
    glyph = [font.getbbox(ch) for ch in text]
    adv = [font.getlength(ch) for ch in text]
    total = sum(adv) + tracking * (len(text) - 1)
    x = center_x - total / 2.0
    for ch, gb, w in zip(text, glyph, adv):
        draw.text((x - gb[0], top_y - gb[1]), ch, font=font, fill=fill)
        x += w + tracking


def render_startup(w=STARTUP_W, h=STARTUP_H):
    """启动页：深海军蓝底 + 居中定稿图标 + 品牌名「鲸影 / WHALEFALL」。"""
    src = load_source()
    canvas = bilinear_gradient(w, h, SPLASH_TOP, SPLASH_TOP, SPLASH_BOTTOM, SPLASH_BOTTOM).convert("RGBA")

    cx = w // 2
    icon_px = round(h * 0.25)
    icon_cy = round(h * 0.36)

    # 图标后方双色柔光（粉 / 青），呼应图标配色
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    r = round(h * 0.23)
    gd.ellipse([cx - r, icon_cy - r, cx + r, icon_cy + r], fill=(255, 120, 200, 96))
    r2 = round(h * 0.17)
    gx2 = cx - round(w * 0.06)
    gy2 = icon_cy + round(h * 0.07)
    gd.ellipse([gx2 - r2, gy2 - r2, gx2 + r2, gy2 + r2], fill=(90, 205, 245, 60))
    glow = glow.filter(ImageFilter.GaussianBlur(round(h * 0.09)))
    canvas = Image.alpha_composite(canvas, glow)

    icon = resize(src, icon_px)
    canvas.alpha_composite(icon, (cx - icon_px // 2, icon_cy - icon_px // 2))

    # 品牌名：鲸影（白）+ 英文副标 WHALEFALL（半透明白）
    tfont, _ = fit_font(APP_NAME, round(h * 0.092))
    tlayer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    _draw_tracked(ImageDraw.Draw(tlayer), APP_NAME, cx, round(h * 0.555), tfont,
                  (255, 255, 255, 255), round(h * 0.020))
    efont, _ = fit_font(EN_NAME, round(h * 0.020))
    _draw_tracked(ImageDraw.Draw(tlayer), EN_NAME, cx, round(h * 0.71), efont,
                  (255, 255, 255, 145), round(h * 0.016))
    canvas = Image.alpha_composite(canvas, tlayer)
    return canvas.convert("RGB")


# --- 通知图标 / 单色主题图标 -------------------------------------------------

def ring_and_play_d(outer_r, inner_r, tri):
    """白环（evenOdd 挖空）+ 播放三角的 512 视口 pathData。"""
    cx = cy = 256
    ox0, ox1 = cx - outer_r, cx + outer_r
    ix0, ix1 = cx - inner_r, cx + inner_r
    outer = (f"M{ox0},{cy}a{outer_r},{outer_r} 0 1,1 {ox1 - ox0},0"
             f"a{outer_r},{outer_r} 0 1,1 -{ox1 - ox0},0z")
    inner = (f"M{ix0},{cy}a{inner_r},{inner_r} 0 1,1 {ix1 - ix0},0"
             f"a{inner_r},{inner_r} 0 1,1 -{ix1 - ix0},0z")
    t = "M{0},{1} L{2},{3} L{4},{5}z".format(*tri)
    return outer + inner, t


def notification_vector_xml():
    ring, tri = ring_and_play_d(186, 136, (226, 190, 346, 256, 226, 322))
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- 由 scripts/gen_app_icon.py 生成，请勿手工编辑 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="512"
    android:viewportHeight="512">
    <path
        android:fillColor="#FFFFFF"
        android:fillType="evenOdd"
        android:pathData="{ring}" />
    <path
        android:fillColor="#FFFFFF"
        android:pathData="{tri}" />
</vector>
"""


def monochrome_vector_xml():
    # 单色主题图标同样收在 66dp 安全区内（环外径 300/512）
    ring, tri = ring_and_play_d(150, 102, (232, 196, 344, 256, 232, 316))
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- 由 scripts/gen_app_icon.py 生成，请勿手工编辑 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="512"
    android:viewportHeight="512">
    <path
        android:fillColor="#FFFFFF"
        android:fillType="evenOdd"
        android:pathData="{ring}" />
    <path
        android:fillColor="#FFFFFF"
        android:pathData="{tri}" />
</vector>
"""


def notification_bitmap(size):
    """白环 + 播放三角的白色剪影，超采样后降采样得到干净边缘。"""
    ss = 8
    big = size * ss
    mask = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(mask)
    k = big / 512.0
    d.ellipse([(256 - 186) * k, (256 - 186) * k, (256 + 186) * k, (256 + 186) * k], fill=255)
    d.ellipse([(256 - 136) * k, (256 - 136) * k, (256 + 136) * k, (256 + 136) * k], fill=0)
    d.polygon([(226 * k, 190 * k), (226 * k, 322 * k), (346 * k, 256 * k)], fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    out.putalpha(mask)
    return out


ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- 由 scripts/gen_app_icon.py 生成，请勿手工编辑 -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""


def save_img(img, rel, **kw):
    path = _path(rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    # Windows 上 Gradle 文件监视器/杀软会瞬时占用 res/ 里的文件，
    # 导致写入随机抛 OSError(EINVAL)。重试几次即可，不是路径问题。
    for attempt in range(IO_RETRIES):
        try:
            img.save(path, **kw)
            break
        except OSError:
            if attempt == IO_RETRIES - 1:
                raise
            time.sleep(0.25)
    print(f"  {rel:60s} {img.size[0]}x{img.size[1]}")


def save_text(text, rel):
    path = _path(rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    print(f"  {rel}")


# --- 自适应图层 --------------------------------------------------------------

def adaptive_layers(src, full):
    """背景：满幅图重度模糊得到与主图衔接的底色；前景：主图缩到 72dp 可视区。"""
    bg = resize(full, ADAPTIVE_CANVAS).filter(ImageFilter.GaussianBlur(64)).convert("RGB")
    fg = Image.new("RGBA", (ADAPTIVE_CANVAS, ADAPTIVE_CANVAS), (0, 0, 0, 0))
    art = resize(full, ADAPTIVE_ICON_PX).convert("RGBA")
    off = (ADAPTIVE_CANVAS - ADAPTIVE_ICON_PX) // 2
    fg.alpha_composite(art, (off, off))
    return bg, fg


def preview_adaptive(bg, fg, out_size=432):
    comp = Image.alpha_composite(bg.convert("RGBA"), fg)
    off = (ADAPTIVE_CANVAS - ADAPTIVE_ICON_PX) // 2
    visible = comp.crop((off, off, off + ADAPTIVE_ICON_PX, off + ADAPTIVE_ICON_PX))
    visible.putalpha(circle_mask(ADAPTIVE_ICON_PX))
    out = Image.new("RGBA", (out_size, out_size), (48, 51, 60, 255))
    out.alpha_composite(visible.resize((out_size - 64, out_size - 64), Image.LANCZOS), (32, 32))
    return out


# --- 预览 / 写入 --------------------------------------------------------------

def do_preview():
    out = "build/icon-preview"
    print(f"[preview] -> {out}/")
    src = load_source()
    full = full_bleed(src)
    save_img(resize(src, 512), f"{out}/rounded_512.png", format="PNG")
    save_img(circle_icon(full, 512), f"{out}/circle_512.png", format="PNG")
    save_img(resize(full, 512), f"{out}/fullbleed_512.png", format="PNG")
    save_img(render_banner(640, 360), f"{out}/banner_640.png", format="PNG")
    save_img(render_banner(320, 180), f"{out}/banner_320.png", format="PNG")
    bg, fg = adaptive_layers(src, full)
    save_img(preview_adaptive(bg, fg), f"{out}/adaptive_circle.png", format="PNG")
    save_img(circle_icon(full, LOGO_PX), f"{out}/logo_600.png", format="PNG")
    save_img(render_startup().resize((1280, 720), Image.LANCZOS), f"{out}/startup_1280.png", format="PNG")
    for px in FAVICON_SIZES:
        save_img(resize(src, px).resize((px * 8, px * 8), Image.NEAREST),
                 f"{out}/favicon_{px}.png", format="PNG")
    for _name, px in NOTIFY_SIZES:
        bar = Image.new("RGBA", (px, px), (32, 33, 36, 255))
        bar.alpha_composite(notification_bitmap(px))
        save_img(bar.resize((px * 8, px * 8), Image.NEAREST),
                 f"{out}/notification_{px}.png", format="PNG")


def do_write():
    src = load_source()
    full = full_bleed(src)

    print("[adaptive layers]")
    bg, fg = adaptive_layers(src, full)
    save_img(bg, f"{MAIN_RES}/drawable/ic_launcher_background.png", format="PNG")
    save_img(fg, f"{MAIN_RES}/drawable/ic_launcher_foreground.png", format="PNG")
    save_text(monochrome_vector_xml(), f"{MAIN_RES}/drawable/ic_launcher_monochrome.xml")
    save_text(ADAPTIVE_XML, f"{MAIN_RES}/mipmap-anydpi-v26/ic_launcher.xml")
    save_text(ADAPTIVE_XML, f"{MAIN_RES}/mipmap-anydpi-v26/ic_launcher_round.xml")

    print("[legacy launcher icons]")
    for name, px in LAUNCHER_SIZES:
        save_img(resize(src, px), f"{MAIN_RES}/mipmap-{name}/ic_launcher.png", format="PNG")
        save_img(circle_icon(full, px), f"{MAIN_RES}/mipmap-{name}/ic_launcher_round.webp",
                 format="WEBP", lossless=True, quality=100)

    print("[play store]")
    save_img(resize(full, PLAY_STORE_PX), "app/src/main/ic_launcher-playstore.png", format="PNG")

    print("[tv banner]")
    for name, w, h in BANNER_SIZES:
        save_img(render_banner(w, h), f"{MAIN_RES}/mipmap-{name}/ic_banner.png", format="PNG")

    print("[in-app logo]")
    # 圆形而非圆角方形：ImgUtil.logo() 对远端 logo 做了 circleCrop()，
    # 本地兜底图必须同为圆形，否则配置里带 logo 时形状会跳变。
    save_img(circle_icon(full, LOGO_PX), f"{MAIN_RES}/drawable-nodpi/ic_logo.png", format="PNG")

    print("[startup splash]")
    save_img(render_startup(), f"{MAIN_RES}/drawable-nodpi/startup_logo.png", format="PNG")

    print("[notification]")
    save_text(notification_vector_xml(), f"{MAIN_RES}/drawable-anydpi/ic_notification.xml")
    for name, px in NOTIFY_SIZES:
        save_img(notification_bitmap(px), f"{MAIN_RES}/drawable-{name}/ic_notification.png", format="PNG")

    print("[web favicon]")
    sizes = sorted(FAVICON_SIZES)
    frames = [resize(src, px) for px in sizes]
    save_img(frames[-1], "app/src/main/assets/favicon.ico", format="ICO",
             sizes=[(px, px) for px in sizes], append_images=frames[:-1])

    print("\nDone.")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--preview", action="store_true",
                    help="只输出预览图到 build/icon-preview/，不改 res/")
    args = ap.parse_args()
    do_preview() if args.preview else do_write()


if __name__ == "__main__":
    main()
