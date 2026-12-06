"""Deterministic, entirely invented study corpus; never reads any real history.

Generation is independent of model outputs/retrieval scores. Gold rationales
quote exact source strings; a separate human review remains required.
"""
from collections import Counter
import csv
import random

from .core import InvalidData, digest, validate_id, validate_text, write_json

CATEGORIES = {'direct': 20, 'paraphrase': 20, 'identifiers': 15,
              'distractors': 15, 'multi_memory': 15, 'changed_decisions': 15}
DOMAINS = ['project_decisions', 'meetings', 'preferences', 'tasks', 'technical_constraints']
MAIN_NAMES = ['Aster', 'Beryl', 'Cobalt', 'Dahlia', 'Ember', 'Fennel', 'Garnet', 'Hazel', 'Indigo', 'Juniper',
              'Kestrel', 'Linden', 'Mallow', 'Nimbus', 'Orchid', 'Pebble', 'Quartz', 'Rowan', 'Saffron', 'Tundra',
              'Umber', 'Vesper', 'Willow', 'Xenia', 'Yarrow', 'Zephyr', 'Alder', 'Bracken', 'Cinder', 'Dune',
              'Elm', 'Flint', 'Grove', 'Heather', 'Iris', 'Jasper', 'Kelpie', 'Laurel', 'Mica', 'Nettle',
              'Opal', 'Plover', 'Quince', 'Reed', 'Sorrel', 'Thistle', 'Urchin', 'Vale', 'Wren', 'Zinnia']
PILOT_NAMES = ['Velatrix', 'Nemoris', 'Caldrin', 'Ostrel', 'Phaedra']


def scenario(index, name, domain, pilot):
    code = ('PX' if pilot else 'MX') + f'{index + 1:03}'
    owner = ('Researcher ' if pilot else 'Coordinator ') + name
    # Distinct facts/identifiers across pilot and main; all names are fictitious.
    month = 'April' if pilot else 'October'
    day = 2 + index % 20
    old = ['amber', 'violet', 'silver', 'green', 'blue'][index % 5]
    new = ['copper', 'white', 'orange', 'black', 'red'][index % 5]
    place = ('north studio ' if pilot else 'south room ') + str(100 + index)
    if domain == 'project_decisions':
        facts = [
            f'{name} project decision {code}-D: the original plan on {month} {day} selected the {old} release channel for the public launch.',
            f'{name} project readiness {code}-R: {owner} must sign the export checklist before the public launch can proceed.',
            f'{name} sandbox decision: the internal training demo uses the {old} channel. This note does not govern the public launch.',
            f'{name} project amendment {code}-A: on {month} {day + 1}, the public launch channel changed from {old} to {new}; the original launch-channel decision is superseded.',
            f'{name} project archive {code}-K: the signed launch checklist is kept in the {place} cabinet, drawer {index % 3 + 1}.',
            f'{name} project constraint {code}-C: the public launch requires both a signed export checklist and a successful offline recovery rehearsal.']
        direct = f'Where is the signed launch checklist kept for the {name} project?'
        paraphrase = f'What preparatory safeguards must the {name} public rollout satisfy?'
        distractor = f'Which {name} note specifies the channel for the internal training demo rather than the public launch?'
        changed = f'Which two notes document the original and revised public launch channel for {name}?'
        multi = f'For {name}, find the required launch safeguards, who signs the checklist, and where that signed checklist is stored.'
    elif domain == 'meetings':
        facts = [
            f'{name} review booking {code}-D: the original invitation places the design review in the {old} room at 09:00 on {month} {day}.',
            f'{name} review responsibility {code}-R: {owner} records the design-review decisions and sends the minutes to the review group.',
            f'{name} rehearsal booking: a separate practice session remains in the {old} room at 09:00. It is not the design review.',
            f'{name} review revision {code}-A: the design review moved from the {old} room to the {new} room at 11:00 on {month} {day + 1}, replacing the original invitation.',
            f'{name} review materials {code}-K: printed design diagrams are stored in the {place} cabinet, drawer {index % 3 + 1}.',
            f'{name} review access {code}-C: attendees must collect a visitor badge and bring a printed design diagram; network access is unavailable in the review room.']
        direct = f'Where are the printed design diagrams for the {name} review?'
        paraphrase = f'How should participants prepare to enter and work in the {name} review room without connectivity?'
        distractor = f'Find the {name} practice-session booking that was not moved with the design review.'
        changed = f'Find the original invitation and replacement room-and-time notice for the {name} design review.'
        multi = f'For the {name} design review, who writes the minutes, what must attendees bring or collect, and where are the diagrams?'
    elif domain == 'preferences':
        facts = [
            f'{name} reading preference {code}-D: the initial choice was the {old} theme for the long-form reading workspace on {month} {day}.',
            f'{name} workspace responsibility {code}-R: {owner} maintains the shared reading configuration and approves changes to its defaults.',
            f'{name} presentation preference: short live presentations use the {old} theme. This preference is separate from long-form reading.',
            f'{name} preference update {code}-A: on {month} {day + 1}, the long-form reading theme changed from {old} to {new}, replacing the initial reading choice.',
            f'{name} workspace archive {code}-K: the approved reading configuration is saved on the offline drive in the {place} cabinet, drawer {index % 3 + 1}.',
            f'{name} reading requirements {code}-C: the reading workspace must disable motion effects and retain adjustable font size. Theme changes cannot remove either setting.']
        direct = f'Where is the approved reading configuration for {name} saved?'
        paraphrase = f'Which accessibility-related settings must survive a redesign of the {name} reading workspace?'
        distractor = f'Find the theme preference for {name} short live presentations, excluding long-form reading.'
        changed = f'Find the evidence for the initial and replacement long-form reading theme in {name}.'
        multi = f'For the {name} reading workspace, locate the required settings, the person approving defaults, and the saved configuration.'
    elif domain == 'tasks':
        facts = [
            f'{name} packing task {code}-D: the initial dispatch plan assigned the {old} crate to the field kit on {month} {day}.',
            f'{name} dispatch responsibility {code}-R: {owner} signs the field-kit inventory before the courier may collect it.',
            f'{name} practice task: the classroom demonstration kit uses the {old} crate and is not part of the courier dispatch.',
            f'{name} dispatch amendment {code}-A: on {month} {day + 1}, the field kit was reassigned from the {old} crate to the {new} crate, replacing its initial dispatch plan.',
            f'{name} inventory location {code}-K: the field-kit inventory sheet is in the {place} cabinet, drawer {index % 3 + 1}.',
            f'{name} dispatch prerequisites {code}-C: courier collection requires a signed inventory and a completed battery check for the field kit.']
        direct = f'Where is the field-kit inventory sheet for {name}?'
        paraphrase = f'What must be completed before the courier is allowed to take the {name} field kit?'
        distractor = f'Find the {name} classroom demonstration crate assignment, not the field-kit dispatch plan.'
        changed = f'Which notes establish the old and new crate assignment for the {name} field kit?'
        multi = f'For {name} dispatch, find who signs the inventory, where the sheet is kept, and which checks authorize courier collection.'
    else:
        facts = [
            f'{name} gateway configuration {code}-D: the initial design on {month} {day} uses the {old} protocol profile for the external telemetry link.',
            f'{name} gateway responsibility {code}-R: {owner} approves the external-link compatibility checklist before deployment.',
            f'{name} simulator configuration: the isolated laboratory simulator retains the {old} profile; it does not connect to external telemetry.',
            f'{name} gateway revision {code}-A: on {month} {day + 1}, the external telemetry link switched from the {old} profile to the {new} profile, superseding the initial design.',
            f'{name} configuration archive {code}-K: the approved compatibility checklist is kept on the offline drive in the {place} cabinet, drawer {index % 3 + 1}.',
            f'{name} gateway constraints {code}-C: external telemetry must work without Internet access and must keep payloads below {120 + index} kilobytes.']
        direct = f'Where is the approved compatibility checklist for the {name} gateway?'
        paraphrase = f'What connectivity and message-size limits constrain the {name} external telemetry gateway?'
        distractor = f'Find the profile for the {name} isolated laboratory simulator, excluding the external telemetry link.'
        changed = f'Which records show the original and revised external telemetry profile for the {name} gateway?'
        multi = f'For the {name} gateway, locate the external-link constraints, the checklist approver, and the checklist storage location.'
    # Alternate two- and three-source questions, with exact complete gold sets.
    if index % 2:
        multi = f'For {name}, provide the note defining {owner}\u2019s responsibility and the note describing the required operational conditions.'
    templates = {'direct': (direct, [4]), 'paraphrase': (paraphrase, [5]),
                 'identifiers': (f'What responsibility is recorded under {code}-R?', [1]),
                 'distractors': (distractor, [2]), 'multi_memory': (multi, [1, 5] if index % 2 else [1, 4, 5]),
                 'changed_decisions': (changed, [0, 3])}
    return facts, templates


def build(pilot=False):
    namespace = 'pilot' if pilot else 'main'
    names = PILOT_NAMES if pilot else MAIN_NAMES
    categories = [c for c, count in CATEGORIES.items() for _ in range(count)]
    rng = random.Random(2026120601)
    if not pilot:
        while True:
            rng.shuffle(categories)
            if all(categories[i] != categories[i + 1] for i in range(0, 100, 2)):
                break
    memories, queries = [], []
    for i, name in enumerate(names):
        domain = DOMAINS[i] if pilot else DOMAINS[i // 10]
        sid = f'{namespace}-s{i + 1:02}'
        facts, templates = scenario(i, name, domain, pilot)
        ids = [f'{sid}-m{j + 1}' for j in range(6)]
        for mid, text in zip(ids, facts):
            memories.append(dict(memory_id=mid, scenario_id=sid, namespace=namespace, domain=domain, text=text))
        cats = ['direct', 'paraphrase', 'multi_memory', 'changed_decisions'] if pilot else categories[2 * i:2 * i + 2]
        for j, category in enumerate(cats):
            text, relevant = templates[category]
            queries.append(dict(query_id=f'{sid}-q{j + 1}', scenario_id=sid, namespace=namespace,
                                category=category, query=text, gold_ids=[ids[k] for k in relevant],
                                relevance=[{'memory_id': ids[k], 'source_quote': facts[k],
                                            'reason': 'This source explicitly supplies one of the facts requested by the question.'} for k in relevant]))
    return {'version': 'hcr-synthetic-v3.1', 'namespace': namespace,
            'origin': 'Invented by an AI coding assistant from domain templates; no real messages or personal data used.',
            'human_review': 'pending', 'memories': memories, 'queries': queries}


def validate(data, pilot=False):
    namespace = 'pilot' if pilot else 'main'
    memories, queries = data['memories'], data['queries']
    expected = (30, 20, 5, 4) if pilot else (300, 100, 50, 2)
    if (len(memories), len(queries)) != expected[:2]:
        raise InvalidData('Dataset record/question quota mismatch')
    memory_map = {r['memory_id']: r for r in memories}
    if len(memory_map) != len(memories) or len({q['query_id'] for q in queries}) != len(queries):
        raise InvalidData('Duplicate dataset IDs')
    if len({q['query'] for q in queries}) != len(queries):
        raise InvalidData('Duplicate questions')
    scenarios = Counter(m['scenario_id'] for m in memories)
    query_scenarios = Counter(q['scenario_id'] for q in queries)
    if len(scenarios) != expected[2] or set(scenarios.values()) != {6} or set(query_scenarios.values()) != {expected[3]} or scenarios.keys() != query_scenarios.keys():
        raise InvalidData('Scenario quotas mismatch')
    if not pilot and Counter(q['category'] for q in queries) != CATEGORIES:
        raise InvalidData('Category quotas mismatch')
    if not pilot and Counter(m['domain'] for m in memories) != {d: 60 for d in DOMAINS}:
        raise InvalidData('Domain quotas mismatch')
    for row in memories:
        validate_id(row['memory_id']); validate_id(row['scenario_id']); validate_text(row['text'])
        if row['namespace'] != namespace:
            raise InvalidData('Wrong memory namespace')
    for query in queries:
        validate_id(query['query_id']); validate_text(query['query'])
        gold = query['gold_ids']
        if query['namespace'] != namespace or not gold or len(set(gold)) != len(gold):
            raise InvalidData('Invalid gold/namespace')
        if query['category'] == 'multi_memory' and len(gold) not in (2, 3):
            raise InvalidData('Multi-memory questions require two or three sources')
        if {r['memory_id'] for r in query['relevance']} != set(gold):
            raise InvalidData('Missing relevance justification')
        for rationale in query['relevance']:
            record = memory_map.get(rationale['memory_id'])
            if record is None or record['scenario_id'] != query['scenario_id'] or rationale['source_quote'] not in record['text']:
                raise InvalidData('Unresolved or unsupported relevance evidence')
    return {'status': 'pass', 'memories': len(memories), 'queries': len(queries),
            'scenarios': len(scenarios), 'categories': dict(Counter(q['category'] for q in queries)),
            'automated_checks': 'quotas, uniqueness, namespace/scenario links, complete rationales with verbatim source quotes',
            'human_review': 'pending; semantic completeness and description faithfulness require review', 'dataset_hash': digest(data)}


def export_review(data, path):
    with path.open('w', newline='') as stream:
        writer = csv.DictWriter(stream, fieldnames=['query_id','scenario_id','category','question','gold_ids','source_evidence','reviewer','reviewed_at','decision','correction_reason'])
        writer.writeheader()
        for q in data['queries']:
            writer.writerow({'query_id': q['query_id'], 'scenario_id': q['scenario_id'], 'category': q['category'],
                             'question': q['query'], 'gold_ids': ';'.join(q['gold_ids']),
                             'source_evidence': '\n'.join(r['memory_id'] + ': ' + r['source_quote'] for r in q['relevance'])})


def generate(directory):
    directory.mkdir(parents=True, exist_ok=True)
    pilot, main = build(True), build(False)
    if set(m['text'] for m in pilot['memories']) & set(m['text'] for m in main['memories']):
        raise InvalidData('Pilot/main facts overlap')
    for data in (pilot, main):
        name = data['namespace']
        path = directory / (name + '.json')
        if path.exists():
            raise InvalidData('Refusing to overwrite study data; use a new version directory')
        write_json(path, data)
        write_json(directory / (name + '-validation.json'), validate(data, name == 'pilot'))
        export_review(data, directory / (name + '-human-review.csv'))
