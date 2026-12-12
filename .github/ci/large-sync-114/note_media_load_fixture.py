"""Generate synthetic long notes and matching private media for the native load test."""

from collections import Counter
import hashlib
import io
import json
from pathlib import Path
import random
import subprocess
import tarfile
import uuid

from PIL import Image, ImageDraw


NOTE_COUNT = 10_700
SAMPLE_NOTES = (1, 5_350, NOTE_COUNT)
EPOCH = 1_798_000_000
MEDIA_NAMESPACE = uuid.UUID('c2305eed-b209-4a05-8f09-ab3217a0ef14')
PARAGRAPHS = (
    'Утром мы открыли рабочий блокнот и проверили план. Записи можно перечитать, сверить с предыдущим вариантом и дополнить после встречи. Для примеров подходят простые предметы и понятные числа.',
    'На второй странице есть наблюдения о погоде, маршруте и времени. Сначала координатор записал итог в отдельную строку, затем участники добавили подробности. Все имена и места в этой записи вымышлены.',
    'В следующем разделе хранится список материалов для проверки. Изображения показывают берег, воду и облака, а аудиозапись содержит короткое описание. Таблица помогает найти строку с нужным значением.',
    'Ближе к концу заметки добавлены рабочие вопросы. Важно, чтобы заголовки оставались понятными и между абзацами сохранялось расстояние. На эту часть удобно перейти с помощью поиска по тексту.',
    'This paragraph records a synthetic observation about a park, a path and a drawing. The archive contains several alternative outlines, a list of changes and a short description of the completed work.',
    'Подготовили несколько пробных вариантов и сравнили их. Один подходит для короткой встречи, другой для подробного отчёта. Номера вариантов видны в таблице, а исходные материалы приложены к самой записи.',
)


def note_title(number):
    return f'StressNote{number:05d}'


def tail_marker(number):
    return f'StressTail{number:05d}'


def text_length(number):
    samples = {1: 12_000, 5_350: 50_000, NOTE_COUNT: 26_000}
    return samples.get(number, 12_000 + (number * 1_817) % 38_001)


def long_text(number):
    randomizer = random.Random(number)
    lead = f'Синтетическая запись {number:05d}\n\n'
    tail = f'\n\n{tail_marker(number)}\n'
    needed = text_length(number) - len(lead) - len(tail)
    paragraphs = []
    available = 0
    while available < needed:
        part = f'{len(paragraphs) + 1}. {randomizer.choice(PARAGRAPHS)}\n\n'
        paragraphs.append(part)
        available += len(part)
    return lead + ''.join(paragraphs)[:needed] + tail


def table_payload(number):
    return json.dumps({'blocks': [{
        'id': f'load-{number:05d}',
        'cells': [[f'Cell{number:05d}', 'План', 'Факт'], ['Группа 1', str(number), '1'], ['Группа 2', '1', '2']],
        'columnWidths': [160, 160, 160], 'rowHeights': [80, 80, 80],
    }]}, ensure_ascii=False, separators=(',', ':'))


def jpeg(width, height, index):
    randomizer = random.Random(index)
    picture = Image.new('RGB', (width, height))
    draw = ImageDraw.Draw(picture)
    for y in range(height):
        shade = 25 * y // height
        draw.line((0, y, width, y), fill=(40 + shade + index * 3, 112 + shade, 151 + shade))
    sun = (width * (2 + index % 4) // 8, height // 4)
    radius = height // 10
    draw.ellipse((sun[0] - radius, sun[1] - radius, sun[0] + radius, sun[1] + radius), fill='#f4bf72')
    for layer in range(3):
        ridge = [(0, height * (5 + layer) // 8)]
        ridge.extend((x, height * (4 + layer) // 8 + randomizer.randrange(height // 8)) for x in range(width // 12, width, width // 12))
        ridge.extend(((width, height * (5 + layer) // 8), (width, height), (0, height)))
        draw.polygon(ridge, fill=(29 + layer * 7, 86 - layer * 6, 81 - layer * 12))
    noise = Image.frombytes('L', picture.size, randomizer.randbytes(width * height)).convert('RGB')
    data = io.BytesIO()
    Image.blend(picture, noise, .10).save(data, format='JPEG', optimize=True, quality=80)
    return data.getvalue()


def speech(folder, index):
    wav = folder / 'voice.wav'
    output = folder / 'voice.m4a'
    text = (f'Note L S. Synthetic voice note number {index}. '
            'The test opens a long note with a table, two pictures and a voice recording. '
            'This audio has been generated specifically for the performance test.')
    subprocess.run(['espeak-ng', '-s', '145', '-w', wav, text], check=True, timeout=30)
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', wav, '-ac', '1', '-ar', '24000',
                    '-c:a', 'aac', '-b:a', '24k', '-movflags', '+faststart', output], check=True, timeout=30)
    duration = subprocess.check_output(['ffprobe', '-v', 'error', '-show_entries', 'format=duration',
                                       '-of', 'default=noprint_wrappers=1:nokey=1', output], text=True, timeout=15)
    duration_ms = round(float(duration) * 1000)
    assert 8_000 <= duration_ms <= 25_000, duration_ms
    return output.read_bytes(), duration_ms


def make_corpus(folder):
    photos = [
        (jpeg(768, 512, index), jpeg(960, 600, index + 12))
        for index in range(12)
    ]
    audio = [speech(folder, index) for index in range(1, 7)]
    assert len({contents for pair in photos for contents in pair}) == 24
    assert len({contents for contents, _ in audio}) == 6
    return photos, audio


def insert_statement(connection, table, columns):
    """Use the production columns and SQL defaults in the installed Room schema."""
    defaults = []
    for _, name, kind, required, default, primary in connection.execute(f'PRAGMA table_info({table})'):
        if name not in columns and required and default is None and not primary:
            defaults.append((name, '' if kind == 'TEXT' else 0))
    names = columns + tuple(name for name, _ in defaults)
    query = f'INSERT INTO {table} ({",".join(names)}) VALUES ({",".join("?" for _ in names)})'
    return query, tuple(value for _, value in defaults)


def catalog(connection):
    notes, tables, characters, min_length, max_length = connection.execute('''
        SELECT COUNT(*), SUM(tablesData <> ''), SUM(LENGTH(content)), MIN(LENGTH(content)), MAX(LENGTH(content))
        FROM notes WHERE title GLOB 'StressNote[0-9][0-9][0-9][0-9][0-9]' AND isDeleted=0
    ''').fetchone()
    photos, audio, photo_bytes, audio_bytes, unique_paths = connection.execute('''
        SELECT SUM(mimeType='image/jpeg'), SUM(mimeType='audio/mp4'),
               SUM(CASE WHEN mimeType='image/jpeg' THEN sizeBytes ELSE 0 END),
               SUM(CASE WHEN mimeType='audio/mp4' THEN sizeBytes ELSE 0 END), COUNT(DISTINCT filePath)
        FROM attachments WHERE noteId BETWEEN 1 AND 10700
    ''').fetchone()
    malformed, = connection.execute('''
        SELECT COUNT(*) FROM (
            SELECT n.id FROM notes n LEFT JOIN attachments a ON a.noteId=n.id
            WHERE n.title GLOB 'StressNote[0-9][0-9][0-9][0-9][0-9]'
            GROUP BY n.id HAVING COUNT(a.id)<>3 OR SUM(a.mimeType='image/jpeg')<>2 OR SUM(a.mimeType='audio/mp4')<>1
        )
    ''').fetchone()
    assert (notes, tables, min_length, max_length) == (NOTE_COUNT, NOTE_COUNT, 12_000, 50_000)
    assert (photos, audio, unique_paths, malformed) == (NOTE_COUNT * 2, NOTE_COUNT, NOTE_COUNT * 3, 0)
    return {'notes': notes, 'tables': tables, 'photos': photos, 'voice_notes': audio,
            'text_characters': characters, 'min_note_characters': min_length, 'max_note_characters': max_length,
            'photo_bytes': photo_bytes, 'voice_bytes': audio_bytes, 'distinct_file_paths': unique_paths}


def populate(connection, tar_path, remote_files, uid, gid, corpus, authoritative=False):
    assert connection.execute('SELECT COUNT(*) FROM notes').fetchone() == (0,)
    assert connection.execute('SELECT COUNT(*) FROM attachments').fetchone() == (0,)
    note_insert, note_defaults = insert_statement(connection, 'notes', (
        'id', 'syncId', 'title', 'content', 'tablesData', 'createdAt', 'updatedAt', 'taskColor', 'dirty',
    ))
    media_columns = (
        'noteId', 'syncId', 'filePath', 'mimeType', 'sizeBytes', 'createdAt',
    )
    if authoritative:
        media_columns += ('expectedSyncSha256',)
    media_insert, media_defaults = insert_statement(connection, 'attachments', media_columns)
    photos, voices = corpus
    payloads = [data for pair in photos for data in pair] + [data for data, _ in voices]
    digests = {data: hashlib.sha256(data).hexdigest() for data in payloads}
    assert len(digests) == len(set(digests.values())) == 30
    groups = Counter()
    with connection, tarfile.open(tar_path, 'w', format=tarfile.USTAR_FORMAT) as storage:
        for number in range(1, NOTE_COUNT + 1):
            at = EPOCH * 1_000 + number * 1_000
            sync = str(uuid.uuid5(MEDIA_NAMESPACE, f'note/{number}'))
            note = (number, sync, note_title(number), long_text(number), table_payload(number), at, at, 'violet', 0)
            connection.execute(note_insert, note + note_defaults)
            images = photos[number % len(photos)]
            recording, _ = voices[number % len(voices)]
            for index, (mime, content) in enumerate((('image/jpeg', images[0]), ('image/jpeg', images[1]), ('audio/mp4', recording))):
                file_id = str(uuid.uuid5(MEDIA_NAMESPACE, f'attachment/{number}/{index}'))
                entry = tarfile.TarInfo(file_id)
                entry.size, entry.uid, entry.gid = len(content), uid, gid
                entry.mode, entry.mtime = 0o600, EPOCH + number
                storage.addfile(entry, io.BytesIO(content))
                values = (number, file_id, f'{remote_files}/{file_id}', mime, len(content), at + index)
                digest = digests[content]
                if authoritative:
                    values += (digest,)
                groups[mime, len(content), digest] += 1
                connection.execute(media_insert, values + media_defaults)
    summary = catalog(connection)
    summary['hash_mode'] = 'authoritative' if authoritative else 'legacy'
    summary['media_groups'] = [
        {'mime': mime, 'bytes': size, 'sha256': digest, 'count': count}
        for (mime, size, digest), count in sorted(groups.items())
    ]
    return summary
