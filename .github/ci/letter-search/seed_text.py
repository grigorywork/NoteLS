"""Stream the long-note text fixture used by the signed load test."""

import gzip
from pathlib import Path
import random
import struct
import sys


NOTE_COUNT = 10_700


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


def write_row(output, title, text, is_locked=False):
    for value in (title, text):
        plain = value.encode('utf-8')
        output.write(struct.pack('>I', len(plain)))
        output.write(plain)
    output.write(bytes([is_locked]))


def write_fixture(path):
    plain = 'NotelsPlainSearchControl'
    russian = 'Тестуникальность'
    character_count = 0
    with path.open('wb') as file, gzip.GzipFile(filename='', mode='wb', fileobj=file, mtime=0, compresslevel=2) as output:
        output.write(struct.pack('>I', NOTE_COUNT + 3))
        for number in range(1, NOTE_COUNT + 1):
            text = long_text(number)
            character_count += len(text)
            if number == 5_350:
                markers = plain + ' ' + russian
                start = len(text) - 200
                text = text[:start] + markers + text[start + len(markers):]
            write_row(output, note_title(number), text)
        write_row(output, 'Visible prefix\0' + plain, 'Текст\0' + russian)
        write_row(output, 'Protected ' + plain, 'Текст ' + russian, is_locked=True)
        write_row(output, 'Kelvin KЭ', 'Проверка ÉЁΣİK 🦆 тестуникальность')
    assert character_count == 331_611_998


if __name__ == '__main__':
    write_fixture(Path(sys.argv[1]))
