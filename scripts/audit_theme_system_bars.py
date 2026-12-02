"""Measure the status clock contrast under app and system theme combinations."""

import argparse
from collections import Counter
import hashlib
import io
import json
from pathlib import Path

from PIL import Image
from drawing_input_probe import DrawingInput
from release_notebook_board_probe import start_notes
import release_settings_gc_probe as ui


def luminance(rgb):
    srgb = [value / 255 for value in rgb]
    return sum(weight * (value / 12.92 if value <= .04045 else ((value + .055) / 1.055) ** 2.4)
               for weight, value in zip((.2126, .7152, .0722), srgb))


def sample(png):
    image = Image.open(io.BytesIO(png)).convert('RGB')
    width, height = image.size
    # The status clock is at the left of the emulator display above the app top bar.
    box = (round(width * .033), round(height * .006), round(width * .102), round(height * .028))
    counts = Counter(image.crop(box).getdata())
    bg, _ = counts.most_common(1)[0]
    bg_luma = luminance(bg)
    visible = [color for color, count in counts.items() if color != bg and count >= 4]
    assert visible, 'Status clock reported no foreground pixels'
    fg = max(visible, key=lambda rgb: abs(luminance(rgb) - bg_luma))
    fg_luma = luminance(fg)
    ratio = (max(bg_luma, fg_luma) + .05) / (min(bg_luma, fg_luma) + .05)
    return {'clock_sample': box, 'background': bg, 'foreground': fg, 'background_luminance': bg_luma,
            'contrast_ratio': round(ratio, 3)}


def main(apk, output):
    output.mkdir(exist_ok=True, parents=True)
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    results = []
    for system in ('no', 'yes'):
        ui.adb('shell', 'cmd', 'uimode', 'night', system)
        for mode, label in (('LIGHT', 'Светлая'), ('DARK', 'Тёмная')):
            ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
            ui.open_settings()
            ui.tap_when_ready(label)
            ui.wait_pref('theme_mode', mode)
            assert ui.selected(label)
            # Open the ordinary app root on a fresh process to keep the viewport constant.
            ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
            start_notes()
            ui.wait_for_control('Новая заметка')
            name = f'system-{system}-app-{mode.lower()}'
            ui.snapshot(name, expected_package=ui.PACKAGE)
            values = sample((output / f'{name}.png').read_bytes())
            assert (values['background_luminance'] < .3) == (mode == 'DARK'), 'Wrong theme background'
            results.append({'system_night': system, 'app_theme': mode, **values})
    report = {'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'cases': results}
    (output / 'status-clock-contrast.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        main(args.apk, args.output)
    finally:
        ui.adb('shell', 'cmd', 'uimode', 'night', 'no')
