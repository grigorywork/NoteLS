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


def sample(png, fractions):
    image = Image.open(io.BytesIO(png)).convert('RGB')
    width, height = image.size
    left, top, right, bottom = fractions
    box = (round(width * left), round(height * top), round(width * right), round(height * bottom))
    counts = Counter(image.crop(box).getdata())
    bg, _ = counts.most_common(1)[0]
    bg_luma = luminance(bg)
    visible = [color for color, count in counts.items() if color != bg and count >= 4]
    assert visible, f'System bar sample has no foreground pixels: {box}'
    fg = max(visible, key=lambda rgb: abs(luminance(rgb) - bg_luma))
    fg_luma = luminance(fg)
    ratio = (max(bg_luma, fg_luma) + .05) / (min(bg_luma, fg_luma) + .05)
    return {'sample': box, 'background': bg, 'foreground': fg, 'background_luminance': bg_luma,
            'contrast_ratio': round(ratio, 3)}


def capture(output, api, system, mode, lifecycle):
    ui.wait_for_control('Новая заметка')
    name = f'system-{system}-app-{mode.lower()}-{lifecycle}'
    ui.snapshot(name, expected_package=ui.PACKAGE)
    png = (output / f'{name}.png').read_bytes()
    status = sample(png, (.033, .006, .102, .028))
    navigation = sample(png, (.168, .948, .312, .993) if api == 28 else (.36, .978, .64, .989))
    assert (status['background_luminance'] < .3) == (mode == 'DARK'), 'Wrong theme background'
    return {'system_night': system, 'app_theme': mode, 'lifecycle': lifecycle,
            'status': status, 'navigation': navigation}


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
            pid = ui.adb('shell', 'pidof', '-s', ui.PACKAGE).strip()
            assert pid.isdecimal()
            ui.tap_when_ready(label)
            ui.wait_pref('theme_mode', mode)
            assert ui.selected(label)
            ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
            ui.wait_for_root(ui.PACKAGE, lambda root: (
                ui.match_path(root, 'Настройки') is not None
                and ui.match_path(root, 'Внешний вид') is not None
                and ui.match_path(root, 'Тема') is None
            ), description='collapsed appearance settings before returning to Notes')
            ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
            results.append(capture(output, api, system, mode, 'live'))
            assert ui.adb('shell', 'pidof', '-s', ui.PACKAGE).strip() == pid
            ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
            start_notes()
            results.append(capture(output, api, system, mode, 'restart'))
    report = {'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'cases': results}
    (output / 'status-clock-contrast.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report))
    assert all(row['status']['contrast_ratio'] >= 4.5 for row in results), report
    assert all(row['navigation']['contrast_ratio'] >= 3 for row in results), report


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        main(args.apk, args.output)
    finally:
        ui.adb('shell', 'cmd', 'uimode', 'night', 'no')
