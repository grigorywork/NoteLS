"""Inspect Room string literals in the already-built signed APK."""

from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import json
import re
import struct
from zipfile import ZipFile


def dex_strings(image):
    if not image.startswith(b'dex\n'):
        raise ValueError('Invalid DEX header')
    count, offset = struct.unpack_from('<II', image, 0x38)
    for index in range(count):
        start = struct.unpack_from('<I', image, offset + index * 4)[0]
        while image[start] & 0x80:
            start += 1
        start += 1
        yield image[start:image.index(b'\0', start)]


def inspect_room(apk, schema):
    schema_bytes = Path(schema).read_bytes()
    database = json.loads(schema_bytes)['database']
    actual_strings = set()
    dex_hashes = {}
    resources_sha256 = None
    with ZipFile(apk) as package:
        for name in package.namelist():
            if re.fullmatch(r'classes\d*\.dex', name):
                content = package.read(name)
                dex_hashes[name] = sha256(content).hexdigest()
                actual_strings.update(dex_strings(content))
        resources_sha256 = sha256(package.read('resources.arsc')).hexdigest()
    if not dex_hashes:
        raise ValueError('No application DEX found')
    expected_ddl = []
    for entity in database['entities']:
        for sql in [entity['createSql'], *(i['createSql'] for i in entity['indices'])]:
            expected_ddl.append(sql.replace('${TABLE_NAME}', entity['tableName']))
    expected_ddl.extend(
        v['createSql'].replace('${VIEW_NAME}', v['viewName']) for v in database['views']
    )
    missing = [sql for sql in expected_ddl if sql.encode() not in actual_strings]
    if missing:
        raise ValueError(f'Room statements absent in DEX: {missing}')
    if database['identityHash'].encode() not in actual_strings:
        raise ValueError('Room identity absent in DEX')
    for sql in database['setupQueries']:
        if sql.encode() not in actual_strings:
            raise ValueError(f'Room setup statement absent in DEX: {sql}')
    return {
        'room_version': database['version'],
        'room_identity': database['identityHash'],
        'room_schema_sha256': sha256(schema_bytes).hexdigest(),
        'room_entity_count': len(database['entities']),
        'room_creation_statements_verified': len(expected_ddl),
        'dex_sha256': dex_hashes,
        'resources_arsc_sha256': resources_sha256,
    }


if __name__ == '__main__':
    parser = ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('schema', type=Path)
    opts = parser.parse_args()
    print(json.dumps(inspect_room(opts.apk, opts.schema), indent=2))
