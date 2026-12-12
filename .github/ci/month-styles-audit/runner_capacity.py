"""Check a GitHub runner's CPU and host/cgroup memory before starting two test JVMs."""

import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys


MIN_BYTES = 5 * 1024**3
MIN_CPUS = 2
PAGE_SIZE = os.sysconf('SC_PAGE_SIZE')
V1_UNLIMITED = sys.maxsize - (sys.maxsize % PAGE_SIZE)


def unescape_mount(value):
    return re.sub(r'\\([0-7]{3})', lambda match: chr(int(match[1], 8)), value)


def cgroup_limits(memberships, mounts):
    groups = {}
    for line in memberships.splitlines():
        _, controllers, path = line.split(':', 2)
        if not controllers:
            groups['cgroup2'] = PurePosixPath(path)
        elif 'memory' in controllers.split(','):
            groups['cgroup'] = PurePosixPath(path)

    limits = {}
    for line in mounts.splitlines():
        before, after = line.split(' - ', 1)
        mount = before.split()
        system, _, options = after.split()
        if system not in groups or (system == 'cgroup' and 'memory' not in options.split(',')):
            continue
        root = PurePosixPath(unescape_mount(mount[3]))
        point = Path(unescape_mount(mount[4]))
        group = groups[system]
        relative = group.relative_to(root) if group.is_relative_to(root) else group.relative_to('/')
        current = point / relative
        filename = 'memory.max' if system == 'cgroup2' else 'memory.limit_in_bytes'
        for directory in (current, *current.parents):
            limit_file = directory / filename
            try:
                value = limit_file.read_text().strip()
            except (FileNotFoundError, PermissionError):
                pass
            else:
                if value == 'max' and system == 'cgroup2':
                    limits[str(limit_file)] = None
                elif not value.isdecimal() or int(value) <= 0:
                    raise ValueError(f'Invalid memory limit in {limit_file}: {value!r}')
                else:
                    number = int(value)
                    # The 64-bit cgroup v1 kernel exposes unlimited as page-aligned LONG_MAX.
                    limits[str(limit_file)] = None if system == 'cgroup' and number >= V1_UNLIMITED else number
            if directory == point:
                break
    return limits


def evaluate(cpus, available, limits):
    finite = [value for value in limits.values() if value is not None]
    effective = min(finite, default=None)
    status = 'limited' if finite else 'unlimited' if limits else 'no readable memory controller; using host memory'
    failures = []
    if cpus < MIN_CPUS:
        failures.append(f'Need {MIN_CPUS} available CPUs, got {cpus}')
    if available < MIN_BYTES:
        failures.append(f'Need {MIN_BYTES} host MemAvailable bytes, got {available}')
    if effective is not None and effective < MIN_BYTES:
        failures.append(f'Need a cgroup memory limit of at least {MIN_BYTES} bytes, got {effective}')
    return dict(cpu_count=cpus, minimum_cpus=MIN_CPUS, host_mem_available_bytes=available,
                minimum_memory_bytes=MIN_BYTES, cgroup_status=status, observed_limits=limits,
                effective_limit_bytes=effective, failures=failures)


def main():
    cpus = int(subprocess.check_output(['nproc'], text=True).strip())
    meminfo = Path('/proc/meminfo').read_text()
    available = re.search(r'^MemAvailable:\s*(\d+)\s+kB$', meminfo, re.M)
    if available is None:
        raise ValueError('Missing MemAvailable in /proc/meminfo')
    groups_path = Path('/proc/self/cgroup')
    limits = cgroup_limits(groups_path.read_text(), Path('/proc/self/mountinfo').read_text()) if groups_path.exists() else {}
    report = evaluate(cpus, int(available[1]) * 1024, limits)
    print(json.dumps(report, indent=2))
    for failure in report['failures']:
        print(failure, file=sys.stderr)
    return bool(report['failures'])


if __name__ == '__main__':
    sys.exit(main())
