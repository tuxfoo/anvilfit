#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""
Builds the exercise library the server seeds itself with
(server/src/main/resources/exercises/library.json.gz) from two open datasets:

- Free Exercise DB (https://github.com/yuhonas/free-exercise-db), released into the public domain
  under the Unlicense.
- wger (https://wger.de), exercise data under CC BY-SA 3.0/4.0 or CC0, each with its authors.

Every entry keeps its source, licence and authors, so the app can credit them and copies stay
under the same licence. Images are left out: they would be large, and loading them from the
projects' servers would tell those servers who looks at what.

Usage:
    python3 build.py fetch RAW_DIR      # download both datasets into RAW_DIR
    python3 build.py build RAW_DIR      # write the library from RAW_DIR

Only the Python standard library is used.
"""
import glob
import gzip
import html
import json
import os
import re
import sys
import time
import urllib.request

OUT = os.path.join(os.path.dirname(__file__), '..', '..', 'server', 'src', 'main', 'resources', 'exercises', 'library.json.gz')
UA = 'AnvilFit exercise library builder (https://github.com/)'

# ---- vocabulary (must match core/.../exercises/Exercises.kt) ----

FEDB_MUSCLES = {
    'abdominals': 'abs', 'abductors': 'abductors', 'adductors': 'adductors', 'biceps': 'biceps', 'calves': 'calves',
    'chest': 'chest', 'forearms': 'forearms', 'glutes': 'glutes', 'hamstrings': 'hamstrings', 'lats': 'lats',
    'lower back': 'lower_back', 'middle back': 'middle_back', 'neck': 'neck', 'quadriceps': 'quads',
    'shoulders': 'shoulders', 'traps': 'traps', 'triceps': 'triceps',
}
WGER_MUSCLES = {
    'Glutes': 'glutes', 'Lats': 'lats', 'Shoulders': 'shoulders', 'Quads': 'quads', 'Chest': 'chest', 'Abs': 'abs',
    'Biceps': 'biceps', 'Triceps': 'triceps', 'Trapezius': 'traps', 'Hamstrings': 'hamstrings',
    'Obliquus externus abdominis': 'obliques', 'Calves': 'calves', 'Serratus anterior': 'serratus',
    'Brachialis': 'biceps', 'Soleus': 'calves',
}
FEDB_EQUIPMENT = {
    'body only': None, None: None, 'machine': 'machine', 'other': 'other', 'foam roll': 'foam_roller',
    'kettlebells': 'kettlebell', 'dumbbell': 'dumbbell', 'cable': 'cable', 'barbell': 'barbell', 'bands': 'resistance_band',
    'medicine ball': 'medicine_ball', 'exercise ball': 'exercise_ball', 'e-z curl bar': 'ez_bar',
}
WGER_EQUIPMENT = {
    'none (bodyweight exercise)': None, 'Dumbbell': 'dumbbell', 'Cable machine': 'cable', 'Barbell': 'barbell',
    'Bench': 'bench', 'Pull-up bar': 'pull_up_bar', 'Resistance band': 'resistance_band', 'Kettlebell': 'kettlebell',
    'Gym mat': 'mat', 'SZ-Bar': 'ez_bar', 'Incline bench': 'incline_bench', 'Swiss Ball': 'exercise_ball',
}
FEDB_CATEGORY = {
    'strength': 'strength', 'stretching': 'stretching', 'plyometrics': 'plyometrics', 'powerlifting': 'powerlifting',
    'olympic weightlifting': 'olympic_weightlifting', 'strongman': 'strongman', 'cardio': 'cardio',
}
LICENSES = {'CC-BY-SA 4': 'CC-BY-SA-4.0', 'CC-BY-SA 3': 'CC-BY-SA-3.0', 'CC0': 'CC0-1.0'}


def fetch(raw):
    os.makedirs(raw, exist_ok=True)

    def get(url, path):
        req = urllib.request.Request(url, headers={'User-Agent': UA})
        with urllib.request.urlopen(req, timeout=60) as r, open(path, 'wb') as f:
            f.write(r.read())

    get('https://raw.githubusercontent.com/yuhonas/free-exercise-db/main/dist/exercises.json', os.path.join(raw, 'fedb.json'))
    offset = 0
    while True:
        path = os.path.join(raw, f'wger_{offset:05d}.json')
        get(f'https://wger.de/api/v2/exerciseinfo/?limit=100&offset={offset}', path)
        page = json.load(open(path))
        offset += 100
        if not page.get('next'):
            break
        time.sleep(1)  # be gentle with a volunteer-run server


def html_to_text(s):
    """wger descriptions are small HTML fragments: lists and paragraphs to Markdown, other tags dropped."""
    s = re.sub(r'(?is)<\s*br\s*/?>', '\n', s)
    out, n, ordered = [], 0, []
    for token in re.split(r'(?is)(<[^>]+>)', s):
        tag = re.match(r'(?is)<\s*(/?)\s*([a-z0-9]+)', token)
        if not tag:
            out.append(html.unescape(token))
            continue
        closing, name = tag.group(1) == '/', tag.group(2).lower()
        if name in ('ol', 'ul'):
            if closing:
                ordered.pop() if ordered else None
                out.append('\n')
            else:
                ordered.append([name == 'ol', 0])
        elif name == 'li' and not closing:
            if ordered:
                ordered[-1][1] += 1
                out.append(f'\n{ordered[-1][1]}. ' if ordered[-1][0] else '\n- ')
            else:
                out.append('\n- ')
        elif name == 'p':
            out.append('\n\n')
    text = ''.join(out)
    text = re.sub(r'[ \t]+', ' ', text)
    text = re.sub(r' *\n *', '\n', text)
    return re.sub(r'\n{3,}', '\n\n', text).strip()


def clean(s):
    s = (s or '').replace('\r\n', '\n').strip()
    # Some entries run their numbered steps together ("posture.2. Draw"): start each on its own line.
    s = re.sub(r'(?<=[.!?)])(\d{1,2})\. (?=[A-Z])', lambda m: '\n' + m.group(1) + '. ', s)
    return re.sub(r'\n{3,}', '\n\n', s)


def key(name):
    return re.sub(r'[^a-z0-9]+', '', name.lower())


def build(raw):
    items = {}

    for e in json.load(open(os.path.join(raw, 'fedb.json'))):
        eq = FEDB_EQUIPMENT.get(e.get('equipment'), 'other')
        items[key(e['name'])] = {
            'id': 'fedb:' + e['id'],
            'name': e['name'].strip(),
            'category': FEDB_CATEGORY.get(e['category'], 'strength'),
            'primaryMuscles': sorted({FEDB_MUSCLES[m] for m in e['primaryMuscles']}),
            'secondaryMuscles': sorted({FEDB_MUSCLES[m] for m in e['secondaryMuscles']} - {FEDB_MUSCLES[m] for m in e['primaryMuscles']}),
            'equipment': [eq] if eq else [],
            'level': e.get('level'),
            'instructions': '\n'.join(f'{i + 1}. {step.strip()}' for i, step in enumerate(e.get('instructions') or []) if step.strip()),
            'source': {'name': 'Free Exercise DB', 'url': 'https://github.com/yuhonas/free-exercise-db', 'license': 'Unlicense', 'authors': []},
        }

    skipped = 0
    for path in sorted(glob.glob(os.path.join(raw, 'wger_*.json'))):
        for e in json.load(open(path))['results']:
            tr = next((t for t in e['translations'] if t['language'] == 2), None)
            if not tr or not tr['name'].strip():
                continue
            k = key(tr['name'])
            if k in items:  # the same exercise from Free Exercise DB (public domain) wins
                skipped += 1
                continue
            primary = {WGER_MUSCLES.get(m['name_en'] or m['name']) for m in e['muscles']} - {None}
            secondary = {WGER_MUSCLES.get(m['name_en'] or m['name']) for m in e['muscles_secondary']} - {None} - primary
            # The HTML keeps list structure; the source text sometimes runs numbered steps together.
            text = clean(html_to_text(tr.get('description') or '') or tr.get('description_source') or '')
            authors = [a for a in (tr.get('author_history') or e.get('author_history') or [tr.get('license_author')]) if a]
            # Some entries name no one: credit the project's contributors, as the licence still asks for credit.
            authors = authors or ['wger contributors']
            lic = LICENSES.get(e['license']['short_name'], e['license']['short_name'])
            items[k] = {
                'id': 'wger:' + e['uuid'],
                'name': tr['name'].strip(),
                'aliases': sorted({a['alias'].strip() for a in tr.get('aliases') or [] if a.get('alias', '').strip()}),
                'category': 'cardio' if e['category']['name'] == 'Cardio' else 'strength',
                'primaryMuscles': sorted(primary),
                'secondaryMuscles': sorted(secondary),
                'equipment': sorted({WGER_EQUIPMENT.get(q['name'], 'other') for q in e['equipment']} - {None}),
                'instructions': text,
                'source': {'name': 'wger', 'url': f"https://wger.de/en/exercise/{e['id']}/view-base", 'license': lic, 'authors': sorted(set(authors))},
            }

    out = sorted(items.values(), key=lambda x: (x['name'].lower(), x['id']))
    for x in out:  # drop empty optional fields
        for f in ('aliases', 'level'):
            if not x.get(f):
                x.pop(f, None)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    data = json.dumps({'exercises': out}, ensure_ascii=False, separators=(',', ':'), sort_keys=True).encode()
    with open(OUT, 'wb') as f:
        # mtime 0: the same input gives the same file.
        f.write(gzip.compress(data, compresslevel=9, mtime=0))
    print(f'{len(out)} exercises ({skipped} wger duplicates of Free Exercise DB left out) -> {os.path.normpath(OUT)}')


if __name__ == '__main__':
    if len(sys.argv) != 3 or sys.argv[1] not in ('fetch', 'build'):
        sys.exit(__doc__)
    (fetch if sys.argv[1] == 'fetch' else build)(sys.argv[2])
