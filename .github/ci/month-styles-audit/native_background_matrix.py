"""Run three matched battery-proxy control windows on an independently verified APK."""

import argparse
import json
from pathlib import Path

from background_observation import observe


def main():
    # These imports come from the exact tested product checkout on the disposable runner.
    from corrective_release_binding import bind
    from release_fingerprint_probe import launch_main
    import release_settings_gc_probe as ui
    import release_widget_clock_probe as clock
    from live_hierarchy_probe import LiveHierarchy
    from widget_clock_host_probe import WidgetClockHost

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--binding', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--seconds', default=180, type=int)
    args = parser.parse_args()
    source, apk = bind(args.apk, args.binding)
    args.output.mkdir(parents=True, exist_ok=False)
    ui.OUT = clock.OUT = args.output
    ui.root_device()
    assert ui.adb('install', '-r', args.apk).strip().endswith('Success')
    assert ui.adb('shell', 'pm', 'clear', ui.PACKAGE).strip() == 'Success'
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    launch_main()
    ui.wait_for_control('Новая заметка')

    def window(name, count, ids, alarms):
        path = args.output / name
        result = observe(path, args.seconds, count)
        assert result['bound_widget_ids'] == ids
        for side in ('before', 'after'):
            assert clock.boundary_alarms((path / f'alarm-{side}.txt').read_text()) == alarms
        return result

    host = WidgetClockHost()
    try:
        host.prepare()
        initial = window('without-widget-before', 0, [], [])
        nonce = clock.start('bind', 'mounted')
        mounted = clock.receive('bind', 'mounted', nonce)
        clock.capture('mounted', nonce, mounted['title'])
        with_widget = window('with-widget', 1, [mounted['widget_id']], [mounted['next_midnight']])
        nonce = clock.start('delete', 'removed')
        clock.receive('delete', 'removed', nonce)
        clock.capture('removed', nonce, 'Owned widget deleted')
        clock.running.wait(lambda: not clock.boundary_alarms(ui.adb('shell', 'dumpsys', 'alarm')),
                           'Last month widget must cancel the local-midnight alarm')
        launch_main(clear_above=True)
        ui.wait_for_control('Новая заметка')
        final = window('without-widget-after', 0, [], [])
    finally:
        host.close()
    result = dict(source=source, apk_sha256=apk, physical_charge_measured=False, active_credit_ms=0,
                  windows=[initial, with_widget, final])
    (args.output / 'background-result.json').write_text(json.dumps(result, indent=2) + '\n')


if __name__ == '__main__':
    main()
