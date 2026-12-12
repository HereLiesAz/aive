"""Builds the creature registry (shared/.../files/creatures.json): one row per creature slug.

A slug is a rig file name. The registry names families and breeds only; it never fixes a trait of an
individual creature (those come from a genome and a seed).

Inputs: files/breeds.json (breed facts), files/rigs/*.rig.json (which slugs exist), the role mapping
in CreatureRigs.kt (which role kinds draw which slug), and breed_names.json (slug -> display name; a
data file so that applying approved names later changes data, not code).

    python3 tools/creature-genome/registry.py            # rewrite creatures.json
    python3 tools/creature-genome/registry.py --check    # exit 1 if creatures.json is out of date
    python3 tools/creature-genome/registry.py --init-names   # write breed_names.json from the current names
"""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
FILES = os.path.join(ROOT, 'shared/src/commonMain/composeResources/files')
BREEDS = os.path.join(FILES, 'breeds.json')
RIGS = os.path.join(FILES, 'rigs')
OUT = os.path.join(FILES, 'creatures.json')
RIG_MAPPING = os.path.join(ROOT, 'shared/src/commonMain/kotlin/com/hereliesaz/geministrator/CreatureRigs.kt')
NAMES = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'breed_names.json')

_PAIR = re.compile(r'NodeCreatureRoleKind\.(\w+)\s+to\s+"([^"]+)"')
_STRING = re.compile(r'"([^"]+)"')


def _block(text, opener):
    """The text from `opener` to its matching close bracket (parens or braces)."""
    start = text.index(opener)
    i = text.index('(', start)
    depth = 0
    for j in range(i, len(text)):
        depth += {'(': 1, ')': -1}.get(text[j], 0)
        if depth == 0:
            return text[i:j + 1]
    raise ValueError('unbalanced block after ' + opener)


def parse_mapping(kotlin):
    """Role mapping from CreatureRigs.kt source: kind -> slug maps, the named-only and generic slugs."""
    by_kind = dict(_PAIR.findall(_block(kotlin, 'val bySlugKind')))
    fallbacks = dict(_PAIR.findall(_block(kotlin, 'val KIND_FALLBACKS')))
    generic = _STRING.findall(_block(kotlin, 'val GENERIC_SLUGS'))
    named_only = _STRING.findall(_block(kotlin, 'val NAMED_ONLY_SLUGS'))
    programmatic = re.search(r'const val PROGRAMMATIC_RIG = "([^"]+)"', kotlin).group(1)
    return {'bySlugKind': by_kind, 'fallbacks': fallbacks, 'generic': generic,
            'namedOnly': named_only, 'programmatic': programmatic}


def role_kinds(mapping):
    """slug -> sorted role kinds drawn with it (own creature, fallback, programmatic or generic)."""
    kinds = {}
    for table in (mapping['bySlugKind'], mapping['fallbacks']):
        for kind, slug in table.items():
            kinds.setdefault(slug, set()).add(kind)
    kinds.setdefault(mapping['programmatic'], set()).add('AutomatedProcess')
    for slug in mapping['generic']:
        kinds.setdefault(slug, set()).add('Generic')
    return {slug: sorted(k) for slug, k in kinds.items()}


def humanize(slug):
    return ' '.join(w.capitalize() for w in slug.split('-'))


def initial_names(breeds, slugs):
    """Current display names: `Genus NNN` for breeds, a plain label for every other slug."""
    named = {b['id']: b['name'] for b in breeds}
    return {slug: named.get(slug) or humanize(slug) for slug in sorted(slugs)}


def build(breeds, rig_slugs, mapping, names):
    """The registry document, one row per slug, sorted by slug. Raises if the inputs disagree."""
    by_breed = {b['id']: b for b in breeds}
    kinds = role_kinds(mapping)
    slugs = set(rig_slugs)
    slugs |= set(by_breed) | set(kinds) | set(mapping['namedOnly'])
    missing_rigs = sorted(slugs - set(rig_slugs))
    if missing_rigs:
        raise ValueError('slugs without a rig file: %s' % missing_rigs)
    missing_names = sorted(slugs - set(names))
    if missing_names:
        raise ValueError('slugs without a name in breed_names.json: %s' % missing_names)
    rows = []
    for slug in sorted(slugs):
        b = by_breed.get(slug)
        rows.append({
            'slug': slug,
            'name': names[slug],
            'genus': b['genus'] if b else None,
            'roleKinds': kinds.get(slug, []),
            'rarity': b['rarity'] if b else None,
            'source': b['source'] if b else 'none',
            'lottery': b['lottery'] if b else None,
            'starter': bool(b['starter']) if b else False,
            'pairsWith': list(b['pairsWith']) if b else [],
        })
    return {'creatures': rows}


def render(doc):
    return json.dumps(doc, indent=1, ensure_ascii=False) + '\n'


def load_inputs():
    with open(BREEDS) as f:
        breeds = json.load(f)['breeds']
    rig_slugs = sorted(f[:-len('.rig.json')] for f in os.listdir(RIGS) if f.endswith('.rig.json'))
    with open(RIG_MAPPING) as f:
        mapping = parse_mapping(f.read())
    return breeds, rig_slugs, mapping


def main(argv):
    breeds, rig_slugs, mapping = load_inputs()
    if '--init-names' in argv:
        names = initial_names(breeds, rig_slugs)
        with open(NAMES, 'w') as f:
            f.write(json.dumps(names, indent=1, ensure_ascii=False) + '\n')
        print('wrote', len(names), 'names')
        return 0
    with open(NAMES) as f:
        names = json.load(f)
    text = render(build(breeds, rig_slugs, mapping, names))
    if '--check' in argv:
        current = open(OUT).read() if os.path.exists(OUT) else ''
        if current != text:
            print('creatures.json is out of date; run registry.py')
            return 1
        return 0
    with open(OUT, 'w') as f:
        f.write(text)
    print(len(json.loads(text)['creatures']), 'creatures')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
