"""Generate synthetic long notes and matching private media for the native load test."""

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
DOCUMENT_INTERVAL = 10
DOCUMENT_BYTES = 15_000_000
DOCUMENT_MIME = 'application/pdf'
SAMPLE_NOTES = (1, 5_350, NOTE_COUNT)
LETTER_SEARCH_SAMPLE = 5_350
LETTER_SEARCH_MARKER = 'NotelsPlainSearchControl'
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


def document_name(number):
    return f'StressDocument{number:05d}.pdf'


def attachment_id(number, index):
    return str(uuid.uuid5(MEDIA_NAMESPACE, f'attachment/{number}/{index}'))


def document_pdf(number):
    """Make one valid PDF with densely written, unique synthetic file contents."""
    text = f'BT /F1 18 Tf 72 730 Td (Synthetic NoteLS document {number:05d}) Tj ET'.encode()
    name = f'fixture-{number:05d}.bin'.encode()
    objects = (
        b'<< /Type /Catalog /Pages 2 0 R /Names << /EmbeddedFiles << /Names [(' + name + b') 6 0 R] >> >> >>',
        b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
        b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R '
        b'/Resources << /Font << /F1 << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> >> >> >>',
        f'<< /Length {len(text)} >>\nstream\n'.encode() + text + b'\nendstream',
    )
    prefix = bytearray(b'%PDF-1.4\n%\xe2\xe3\xcf\xd3\n')
    offsets = []
    for index, body in enumerate(objects, 1):
        offsets.append(len(prefix))
        prefix.extend(f'{index} 0 obj\n'.encode() + body + b'\nendobj\n')
    offsets.append(len(prefix))
    suffix = (b'\nendstream\nendobj\n6 0 obj\n<< /Type /Filespec /F (' + name
              + b') /EF << /F 5 0 R >> >>\nendobj\n')

    def stream_start(length):
        return f'5 0 obj\n<< /Type /EmbeddedFile /Length {length:08d} >>\nstream\n'.encode()

    def xref(length):
        end = len(prefix) + len(stream_start(length)) + length
        starts = [*offsets, end + len(b'\nendstream\nendobj\n')]
        rows = ''.join(f'{offset:010d} 00000 n \n' for offset in starts)
        return (f'xref\n0 7\n0000000000 65535 f \n{rows}trailer\n'
                f'<< /Size 7 /Root 1 0 R >>\nstartxref\n{end + len(suffix):010d}\n%%EOF\n').encode()

    length = DOCUMENT_BYTES - len(prefix) - len(stream_start(0)) - len(suffix) - len(xref(0))
    assert length > 0
    content = hashlib.shake_256(f'NoteLS load document {number}'.encode()).digest(length)
    pdf = bytes(prefix) + stream_start(length) + content + suffix + xref(length)
    assert len(pdf) == DOCUMENT_BYTES
    return pdf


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
    text = lead + ''.join(paragraphs)[:needed] + tail
    if number == LETTER_SEARCH_SAMPLE:
        start = len(text) - 200
        text = text[:start] + LETTER_SEARCH_MARKER + text[start + len(LETTER_SEARCH_MARKER):]
    return text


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


def document_rows(connection, remote_files):
    rows = connection.execute('''
        SELECT n.id, n.title, n.syncId, a.syncId, a.filePath, a.displayName, a.sizeBytes
        FROM attachments a JOIN notes n ON n.id=a.noteId
        WHERE a.mimeType=? ORDER BY n.id
    ''', (DOCUMENT_MIME,)).fetchall()
    expected = []
    for number in range(DOCUMENT_INTERVAL, NOTE_COUNT + 1, DOCUMENT_INTERVAL):
        note_id = str(uuid.uuid5(MEDIA_NAMESPACE, f'note/{number}'))
        file_id = attachment_id(number, 3)
        expected.append((number, note_title(number), note_id, file_id,
                         f'{remote_files}/{file_id}', document_name(number), DOCUMENT_BYTES))
    assert rows == expected, 'Exact every-tenth-note document ownership or metadata changed'
    return rows


def catalog(connection, remote_files):
    notes, tables, characters, min_length, max_length = connection.execute('''
        SELECT COUNT(*), SUM(tablesData <> ''), SUM(LENGTH(content)), MIN(LENGTH(content)), MAX(LENGTH(content))
        FROM notes WHERE title GLOB 'StressNote[0-9][0-9][0-9][0-9][0-9]' AND isDeleted=0
    ''').fetchone()
    photos, audio, photo_bytes, audio_bytes, unique_paths = connection.execute('''
        SELECT SUM(mimeType='image/jpeg'), SUM(mimeType='audio/mp4'),
               SUM(CASE WHEN mimeType='image/jpeg' THEN sizeBytes ELSE 0 END),
               SUM(CASE WHEN mimeType='audio/mp4' THEN sizeBytes ELSE 0 END), COUNT(DISTINCT filePath)
        FROM attachments WHERE noteId BETWEEN 1 AND ?
    ''', (NOTE_COUNT,)).fetchone()
    malformed, = connection.execute('''
        SELECT COUNT(*) FROM (
            SELECT n.id FROM notes n LEFT JOIN attachments a ON a.noteId=n.id
            WHERE n.title GLOB 'StressNote[0-9][0-9][0-9][0-9][0-9]'
            GROUP BY n.id
            HAVING COUNT(a.id)<>3+(n.id % ?=0) OR SUM(a.mimeType='image/jpeg')<>2
                OR SUM(a.mimeType='audio/mp4')<>1 OR SUM(a.mimeType=? )<>(n.id % ?=0)
        )
    ''', (DOCUMENT_INTERVAL, DOCUMENT_MIME, DOCUMENT_INTERVAL)).fetchone()
    documents = document_rows(connection, remote_files)
    assert (notes, tables, min_length, max_length) == (NOTE_COUNT, NOTE_COUNT, 12_000, 50_000)
    assert (photos, audio, unique_paths, malformed) == (NOTE_COUNT * 2, NOTE_COUNT, NOTE_COUNT * 3 + len(documents), 0)
    return {'notes': notes, 'tables': tables, 'photos': photos, 'voice_notes': audio,
            'text_characters': characters, 'min_note_characters': min_length, 'max_note_characters': max_length,
            'photo_bytes': photo_bytes, 'voice_bytes': audio_bytes, 'distinct_file_paths': unique_paths,
            'documents': len(documents), 'document_bytes': sum(row[-1] for row in documents),
            'document_bytes_per_file': DOCUMENT_BYTES, 'document_note_interval': DOCUMENT_INTERVAL}


def populate(connection, archive_stream, remote_files, uid, gid, corpus):
    assert connection.execute('SELECT COUNT(*) FROM notes').fetchone() == (0,)
    assert connection.execute('SELECT COUNT(*) FROM attachments').fetchone() == (0,)
    note_insert, note_defaults = insert_statement(connection, 'notes', (
        'id', 'syncId', 'title', 'content', 'tablesData', 'createdAt', 'updatedAt', 'taskColor', 'dirty',
    ))
    media_insert, media_defaults = insert_statement(connection, 'attachments', (
        'noteId', 'syncId', 'filePath', 'mimeType', 'sizeBytes', 'createdAt', 'displayName',
    ))
    photos, voices = corpus
    document_digests = {}
    with connection, tarfile.open(fileobj=archive_stream, mode='w|', format=tarfile.USTAR_FORMAT,
                                  bufsize=1024 * 1024) as storage:
        for number in range(1, NOTE_COUNT + 1):
            at = EPOCH * 1_000 + number * 1_000
            sync = str(uuid.uuid5(MEDIA_NAMESPACE, f'note/{number}'))
            note = (number, sync, note_title(number), long_text(number), table_payload(number), at, at, 'violet', 0)
            connection.execute(note_insert, note + note_defaults)
            images = photos[number % len(photos)]
            recording, _ = voices[number % len(voices)]
            files = [('image/jpeg', images[0], None), ('image/jpeg', images[1], None), ('audio/mp4', recording, None)]
            if number % DOCUMENT_INTERVAL == 0:
                files.append((DOCUMENT_MIME, document_pdf(number), document_name(number)))
            for index, (mime, content, name) in enumerate(files):
                file_id = attachment_id(number, index)
                entry = tarfile.TarInfo(file_id)
                entry.size, entry.uid, entry.gid = len(content), uid, gid
                entry.mode, entry.mtime = 0o600, EPOCH + number
                storage.addfile(entry, io.BytesIO(content))
                values = (number, file_id, f'{remote_files}/{file_id}', mime, len(content), at + index, name)
                connection.execute(media_insert, values + media_defaults)
                if mime == DOCUMENT_MIME:
                    document_digests[file_id] = hashlib.sha256(content).hexdigest()
    assert len(set(document_digests.values())) == len(document_digests) == NOTE_COUNT // DOCUMENT_INTERVAL
    return catalog(connection, remote_files), document_digests
