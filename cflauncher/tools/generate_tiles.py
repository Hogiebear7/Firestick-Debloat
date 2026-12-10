#!/usr/bin/env python3
"""
Generate custom dock banner images for the CleanFrame launcher.

Outputs 1280x720 PNGs into ../assets/tiles/. The launcher references them by
file:///android_asset/tiles/<name>.png for specific packages (see LauncherActivity.java
overrideTile map). Re-run after tweaking: `python tools/generate_tiles.py`.

Each tile is the SAME house style: dark gradient + accent glow + a rounded "badge" on the
left + wordmark + letter-spaced sublabel. The badge holds the app's REAL logo (pulled from
its installed APK into tools/logos/<pkg>.icon.png) rather than a generic glyph, so the dock
keeps each app's own branding but in one consistent frame. If no logo file is found for a
tile it falls back to a drawn glyph/monogram.
"""
import os
from PIL import Image, ImageDraw, ImageFont, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "..", "assets")
FONT = os.path.join(ASSETS, "fonts", "Geist-Variable.ttf")
OUT = os.path.join(ASSETS, "tiles")
LOGOS = os.path.join(HERE, "logos")
os.makedirs(OUT, exist_ok=True)

W, H = 1280, 720


def font(size, weight=700):
    f = ImageFont.truetype(FONT, size)
    try:
        f.set_variation_by_axes([weight])
    except Exception:
        pass
    return f


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def vgrad(size, top, bottom):
    w, h = size
    img = Image.new("RGB", size)
    px = img.load()
    for y in range(h):
        c = lerp(top, bottom, y / max(1, h - 1))
        for x in range(w):
            px[x, y] = c
    return img


def rounded_mask(size, radius):
    m = Image.new("L", size, 0)
    d = ImageDraw.Draw(m)
    d.rounded_rectangle([0, 0, size[0] - 1, size[1] - 1], radius=radius, fill=255)
    return m


def glow(center, radius, color, alpha, blur):
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    cx, cy = center
    d.ellipse([cx - radius, cy - radius, cx + radius, cy + radius],
              fill=color + (alpha,))
    return layer.filter(ImageFilter.GaussianBlur(blur))


def centered_text(draw, box, text, fnt, fill):
    x0, y0, x1, y1 = box
    bb = draw.textbbox((0, 0), text, font=fnt)
    tw, th = bb[2] - bb[0], bb[3] - bb[1]
    draw.text((x0 + (x1 - x0 - tw) / 2 - bb[0],
               y0 + (y1 - y0 - th) / 2 - bb[1]), text, font=fnt, fill=fill)


def load_logo(pkg):
    """Return the app's extracted logo as RGBA, or None. Prefers the square icon."""
    if not pkg:
        return None
    for suffix in (".icon.png", ".banner.png"):
        p = os.path.join(LOGOS, pkg + suffix)
        if os.path.isfile(p):
            try:
                img = Image.open(p).convert("RGBA")
                if img.width >= 24 and img.height >= 24:
                    return img
            except Exception:
                pass
    return None


def dominant_accent(logo, fallback):
    """A vivid representative colour from the logo, for the glow + sublabel + background tint."""
    if logo is None:
        return fallback
    small = logo.resize((48, 48))
    px = small.load()
    rs = gs = bs = wsum = 0
    for y in range(48):
        for x in range(48):
            r, g, b, a = px[x, y]
            if a < 140:
                continue
            mx, mn = max(r, g, b), min(r, g, b)
            sat = mx - mn
            if mx < 45:                      # skip near-black
                continue
            if sat < 25 and mx > 210:        # skip near-white/grey
                continue
            weight = sat * sat + 20
            rs += r * weight; gs += g * weight; bs += b * weight; wsum += weight
    if wsum == 0:
        return fallback
    c = [rs // wsum, gs // wsum, bs // wsum]
    mx = max(c) or 1
    boost = min(1.0, 235.0 / mx)
    c = [min(255, int(v * (0.6 + 0.4 * boost))) for v in c]
    return tuple(c)


def badge_from_logo(logo, size, radius):
    """A rounded card = the app's real icon scaled to fill it, with rounded corners."""
    lw, lh = logo.size
    # square icons (our dumps are 384x384) fill the badge; others cover-crop to square
    scale = max(size / lw, size / lh)
    nw, nh = max(1, int(round(lw * scale))), max(1, int(round(lh * scale)))
    lg = logo.resize((nw, nh), Image.LANCZOS)
    panel = Image.new("RGBA", (size, size), (14, 17, 24, 255))
    panel.alpha_composite(lg, ((size - nw) // 2, (size - nh) // 2))
    panel.putalpha(rounded_mask((size, size), radius))
    return panel


def draw_glyph(bd, glyph, bcx, bcy, acc2):
    if glyph == "play":
        s = 56
        bd.polygon([(bcx - s + 10, bcy - s), (bcx - s + 10, bcy + s),
                    (bcx + s + 14, bcy)], fill=(255, 255, 255, 240))
    elif glyph == "download":
        white = (255, 255, 255, 240)
        bd.rounded_rectangle([bcx - 17, bcy - 64, bcx + 17, bcy + 6], radius=8, fill=white)
        bd.polygon([(bcx - 52, bcy - 2), (bcx + 52, bcy - 2), (bcx, bcy + 66)], fill=white)
        bd.rounded_rectangle([bcx - 60, bcy + 80, bcx + 60, bcy + 100], radius=10, fill=white)
    elif glyph == "shield":
        white = (255, 255, 255, 242)
        pts = [(bcx - 58, bcy - 56), (bcx + 58, bcy - 56), (bcx + 58, bcy + 2),
               (bcx, bcy + 72), (bcx - 58, bcy + 2)]
        bd.polygon(pts, fill=white)
        bd.line([(bcx - 26, bcy - 2), (bcx - 6, bcy + 20), (bcx + 30, bcy - 24)],
                fill=acc2 + (255,), width=16, joint="curve")
    elif glyph == "netflixN":
        red = (229, 9, 20, 255); dark = (150, 5, 14, 255)
        Wn, Hn, t = 118, 156, 36
        xl = bcx - Wn / 2; xr = bcx + Wn / 2 - t
        top = bcy - Hn / 2; bot = bcy + Hn / 2
        # diagonal "fold" first, then the two crisp vertical bars over it
        bd.polygon([(xl, top), (xl + t, top), (xr + t, bot), (xr, bot)], fill=dark)
        bd.rectangle([xl, top, xl + t, bot], fill=red)
        bd.rectangle([xr, top, xr + t, bot], fill=red)
    elif glyph == "spotify":
        # three stacked "sound wave" arches (dark on the green badge), bowing UP, widest at top
        dark = (0, 0, 0, 242)
        for (dy, hw, vh, wd) in [(-20, 88, 70, 23), (26, 66, 52, 20), (60, 44, 36, 16)]:
            bd.arc([bcx - hw, bcy + dy - vh, bcx + hw, bcy + dy + vh],
                   start=200, end=340, fill=dark, width=wd)


def make(name, word, sub, logo_pkg=None, accent=None, glyph=None, badge_fill=None):
    logo = load_logo(logo_pkg)
    acc1 = accent or dominant_accent(logo, (120, 135, 165))
    acc2 = tuple(max(0, int(c * 0.62)) for c in acc1)
    bg_top = tuple(min(40, int(c * 0.16) + 6) for c in acc1)
    bg_bottom = (5, 6, 11)

    base = vgrad((W, H), bg_top, bg_bottom).convert("RGBA")
    base.alpha_composite(glow((235, 360), 360, acc1, 120, 140))
    base.alpha_composite(glow((W, 40), 520, (0, 0, 0), 150, 200))

    d = ImageDraw.Draw(base)
    bx0, by0, bsize = 96, 250, 220

    if logo is not None:
        base.alpha_composite(badge_from_logo(logo, bsize, 48), (bx0, by0))
    else:
        if badge_fill:
            badge = Image.new("RGBA", (bsize, bsize), badge_fill + (255,))
        else:
            badge = vgrad((bsize, bsize), acc1, acc2).convert("RGBA")
        badge.putalpha(rounded_mask((bsize, bsize), 48))
        base.alpha_composite(badge, (bx0, by0))
        bd = ImageDraw.Draw(base)
        bcx, bcy = bx0 + bsize / 2, by0 + bsize / 2
        if glyph and glyph not in ("play", "download", "shield", "netflixN", "spotify"):
            centered_text(bd, (bx0, by0 - 6, bx0 + bsize, by0 + bsize),
                          glyph, font(150, 800), (255, 255, 255, 245))
        else:
            draw_glyph(bd, glyph, bcx, bcy, acc2)

    # Wordmark + sublabel
    tx = bx0 + bsize + 56
    wf = font(150, 800)
    sf = font(40, 600)
    wbb = d.textbbox((0, 0), word, font=wf)
    wh = wbb[3] - wbb[1]
    sgap = 26
    sbb = d.textbbox((0, 0), sub, font=sf)
    sh = sbb[3] - sbb[1]
    block_h = wh + sgap + sh
    ty = (H - block_h) / 2
    d.text((tx - wbb[0], ty - wbb[1]), word, font=wf, fill=(244, 247, 251, 255))
    sx = tx
    sy = ty + wh + sgap
    for ch in sub:
        d.text((sx - sbb[0], sy - sbb[1]), ch, font=sf, fill=acc1 + (235,))
        cb = d.textbbox((0, 0), ch, font=sf)
        sx += (cb[2] - cb[0]) + 10

    out = os.path.join(OUT, name + ".png")
    base.convert("RGB").save(out, "PNG")
    print("wrote", name, "| accent", acc1, "|", ("logo" if logo is not None else "glyph:" + str(glyph)))


# ---- the 12 dock tiles, in dock order ----
make("tivimate",    "TiviMate",    "IPTV PLAYER",  logo_pkg="ar.tvplayer.tv")
make("nuvio",       "Nuvio",       "STREAMING",    logo_pkg="com.nuvio.tv")
make("arvio",       "Arvio",       "IPTV PANEL",   logo_pkg="com.arvio.tv.panel")
make("nordvpn",     "NordVPN",     "SECURE VPN",   logo_pkg="com.nordvpn.android", accent=(72, 130, 255))
make("downloader",  "Downloader",  "APPS & FILES", logo_pkg="com.esaba.downloader")
make("rethink",     "Rethink",     "AD BLOCKER",   logo_pkg="com.celzero.bravedns", accent=(52, 211, 153))
make("youtube",     "YouTube",     "VIDEOS",       logo_pkg="com.amazon.firetv.youtube", accent=(255, 72, 72))
# Netflix: the app icon is the full "NETFLIX" wordmark; user wants the "N" mark -> draw it.
make("netflix",     "Netflix",     "STREAMING",    accent=(229, 9, 20), glyph="netflixN", badge_fill=(11, 11, 13))
make("crunchyroll", "Crunchyroll", "ANIME",        logo_pkg="com.crunchyroll.crunchyroid", accent=(244, 117, 33))
make("skyglass",    "Sky Glass",   "IPTV",         logo_pkg="com.equiptv.xciptvskyglas")
make("ibiptv",      "ib iptv",     "IPTV PLAYER",  logo_pkg="ib.player")
# Vader keeps its stylised "V" mark (user: "the 'V' for vader is fine").
make("vader",       "Vader",       "STREAMS",      accent=(255, 72, 84), glyph="V")
# Spotify: real logo (user-supplied green circle mark) composited into the badge.
make("spotify",     "Spotify",     "MUSIC",        logo_pkg="com.spotify.tv.android", accent=(30, 215, 96))

print("done")
