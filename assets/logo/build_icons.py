"""Pulse: builds every app icon from the vector paths in pulse.svg.

Run from the repository root: python3 assets/logo/build_icons.py
Writes the Android adaptive icon layers (vector), the legacy raster mipmaps, the Play Store icon
and the desktop app's icons. Needs Inkscape or Chromium, and Pillow.
"""
import os, shutil, subprocess, sys, tempfile
from pathlib import Path
from xml.etree import ElementTree as ET
from PIL import Image

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
RES = os.path.join(ROOT, 'app/src/main/res')
MASTER = os.path.join(ROOT, 'assets/logo/pulse.svg')


def svg(size, rounded=True):
    with open(MASTER) as source:
        text = source.read().replace('width="512" height="512"', f'width="{size}" height="{size}"', 1)
    return text if rounded else text.replace('rx="116"', 'rx="0"')


def render(svg_text, size):
    if shutil.which('inkscape'):
        import io
        png = subprocess.run(['inkscape', '--pipe', '--export-type=png', '--export-filename=-',
                              f'--export-width={size}', f'--export-height={size}'],
                             input=svg_text.encode(), stdout=subprocess.PIPE, check=True)
        return Image.open(io.BytesIO(png.stdout)).convert('RGBA')
    chrome = shutil.which('chromium') or shutil.which('google-chrome')
    if not chrome:
        chrome = str(next(Path('/opt/pw-browsers').glob('chromium-*/chrome-linux/chrome')))
    with tempfile.TemporaryDirectory() as tmp:
        page = os.path.join(tmp, 'icon.html')
        with open(page, 'w') as f:
            f.write('<html><body style="margin:0;background:transparent">%s</body></html>' % svg_text)
        out = os.path.join(tmp, 'icon.png')
        subprocess.run([chrome, '--headless', '--no-sandbox', '--disable-gpu', '--hide-scrollbars', '--default-background-color=00000000',
                        '--screenshot=' + out, '--window-size=%d,%d' % (size, size + 128), 'file://' + page], check=True, capture_output=True)
        return Image.open(out).convert('RGBA').crop((0, 0, size, size))


def vector(mono=False, scale=0.68, size_dp=108):
    # A shared 512-unit viewport keeps SVG and adaptive paths aligned.
    master = ET.parse(MASTER)
    gradients = {g.get('id'): g for g in master.findall('.//{*}linearGradient')}
    offset = 256 * (1 - scale)
    paths = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<!-- Generated from assets/logo/pulse.svg by build_icons.py -->',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"',
        f'    android:width="{size_dp}dp" android:height="{size_dp}dp" android:viewportWidth="512" android:viewportHeight="512">',
        f'    <group android:scaleX="{scale}" android:scaleY="{scale}" android:translateX="{offset:.2f}" android:translateY="{offset:.2f}">',
    ]
    for path in master.findall('./{*}g/{*}path'):
        fill, stroke = path.get('fill'), path.get('stroke')
        width = path.get('stroke-width')
        if mono:
            if fill != 'none':
                fill, stroke, width = '#FFFFFF', None, None
            else:
                stroke = '#FFFFFF'
        attrs = [f'android:pathData="{path.get("d")}"']
        inner = []
        if width:
            attrs.append(f'android:strokeWidth="{width}" android:strokeLineCap="round" android:strokeLineJoin="round"')
        for prop, paint in [('fillColor', fill), ('strokeColor', stroke)]:
            if not paint or paint == 'none':
                continue
            if not paint.startswith('url'):
                attrs.append(f'android:{prop}="{paint}"')
                continue
            gradient = gradients[paint[5:-1]]
            coords = ' '.join(f'android:{key}="{gradient.get(src)}"' for key, src in
                              [('startX', 'x1'), ('startY', 'y1'), ('endX', 'x2'), ('endY', 'y2')])
            inner.append(f'            <aapt:attr name="android:{prop}"><gradient {coords}>')
            for stop in gradient:
                inner.append(f'                <item android:offset="{stop.get("offset")}" android:color="{stop.get("stop-color")}"/>')
            inner.append('            </gradient></aapt:attr>')
        paths.append('        <path ' + ' '.join(attrs) + ('>' if inner else '/>'))
        if inner:
            paths.extend(inner + ['        </path>'])
    return '\n'.join(paths + ['    </group>', '</vector>', ''])


def main():
    with open(os.path.join(RES, 'drawable/ic_launcher_foreground.xml'), 'w') as f:
        f.write(vector())
    with open(os.path.join(RES, 'drawable/ic_launcher_monochrome.xml'), 'w') as f:
        f.write(vector(mono=True))
    # The notification's small icon and the logo on the About screen: one colour, edge to edge.
    with open(os.path.join(RES, 'drawable/small_icon.xml'), 'w') as f:
        f.write(vector(mono=True, scale=1.0, size_dp=24))
    sizes = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for density, px in sizes.items():
        folder = os.path.join(RES, 'mipmap-' + density)
        square = render(svg(px * 4), px * 4).resize((px, px), Image.LANCZOS)
        round_ = Image.new('RGBA', (px * 4, px * 4))
        full = render(svg(px * 4, rounded=False), px * 4)
        mask = Image.new('L', (px * 4, px * 4))
        from PIL import ImageDraw
        ImageDraw.Draw(mask).ellipse((0, 0, px * 4 - 1, px * 4 - 1), fill=255)
        round_.paste(full, (0, 0), mask)
        round_ = round_.resize((px, px), Image.LANCZOS)
        for name, img in (('ic_launcher', square), ('ic_launcher_round', round_)):
            img.save(os.path.join(folder, name + '.webp'), 'WEBP', lossless=True)
        square.save(os.path.join(folder, 'ic_launcher_static.png'))
    big = render(svg(512), 512)
    for name in ['assets/ic_launcher-playstore.png', 'app/src/main/ic_launcher-playstore.png']:
        big.save(os.path.join(ROOT, name))
    store = os.path.join(ROOT, 'fastlane/metadata/android/en-US/images/icon.png')
    if os.path.isdir(os.path.dirname(store)):
        big.save(store)
    # Desktop: a PNG for Linux, an ICO with several sizes for Windows.
    icons = os.path.join(ROOT, 'desktop/icons')
    os.makedirs(icons, exist_ok=True)
    big.save(os.path.join(icons, 'pulse.png'))
    big.save(os.path.join(icons, 'pulse.ico'), sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
    print('icons written')


if __name__ == '__main__':
    sys.exit(main())
