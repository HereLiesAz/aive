import json
import os
import unittest

import registry

KOTLIN = '''
    val GENERIC_SLUGS = listOf("generic-01", "generic-02")
    val NAMED_ONLY_SLUGS = listOf(
        "old-one",
    )
    val KIND_FALLBACKS: Map<NodeCreatureRoleKind, String> = mapOf(
        NodeCreatureRoleKind.DataEngineer to "alpha",
    )
    const val PROGRAMMATIC_RIG = "neuron"
    val bySlugKind: Map<NodeCreatureRoleKind, String> = mapOf(
        NodeCreatureRoleKind.Orchestrator to "creature", // 001
        NodeCreatureRoleKind.Researcher to "alpha",
        NodeCreatureRoleKind.DataScientist to "alpha",
    )
'''

BREEDS = [
    {'id': 'alpha', 'name': 'Genus 001', 'genus': 'Genus', 'rarity': 'Common', 'source': 'both',
     'lottery': None, 'starter': True, 'pairsWith': ['beta']},
    {'id': 'beta', 'name': 'Genus 002', 'genus': 'Genus', 'rarity': 'Rare', 'source': 'store',
     'lottery': 'rare', 'starter': False, 'pairsWith': []},
]
RIGS = ['alpha', 'beta', 'creature', 'generic-01', 'generic-02', 'neuron', 'old-one']


class RegistryTest(unittest.TestCase):
    def setUp(self):
        self.mapping = registry.parse_mapping(KOTLIN)
        self.names = registry.initial_names(BREEDS, RIGS)

    def test_parse_mapping(self):
        self.assertEqual(self.mapping['bySlugKind'],
                         {'Orchestrator': 'creature', 'Researcher': 'alpha', 'DataScientist': 'alpha'})
        self.assertEqual(self.mapping['fallbacks'], {'DataEngineer': 'alpha'})
        self.assertEqual(self.mapping['generic'], ['generic-01', 'generic-02'])
        self.assertEqual(self.mapping['namedOnly'], ['old-one'])
        self.assertEqual(self.mapping['programmatic'], 'neuron')

    def test_role_kinds(self):
        kinds = registry.role_kinds(self.mapping)
        self.assertEqual(kinds['alpha'], ['DataEngineer', 'DataScientist', 'Researcher'])
        self.assertEqual(kinds['neuron'], ['AutomatedProcess'])
        self.assertEqual(kinds['generic-02'], ['Generic'])
        self.assertNotIn('old-one', kinds)

    def test_initial_names(self):
        self.assertEqual(self.names['alpha'], 'Genus 001')
        self.assertEqual(self.names['generic-01'], 'Generic 01')
        self.assertEqual(self.names['old-one'], 'Old One')

    def test_build_rows(self):
        rows = {r['slug']: r for r in registry.build(BREEDS, RIGS, self.mapping, self.names)['creatures']}
        self.assertEqual(sorted(rows), RIGS)
        self.assertEqual(rows['alpha']['pairsWith'], ['beta'])
        self.assertTrue(rows['alpha']['starter'])
        self.assertEqual(rows['beta']['lottery'], 'rare')
        self.assertEqual(rows['beta']['source'], 'store')
        self.assertEqual(rows['old-one'], {
            'slug': 'old-one', 'name': 'Old One', 'genus': None, 'roleKinds': [], 'rarity': None,
            'source': 'none', 'lottery': None, 'starter': False, 'pairsWith': []})

    def test_name_is_data(self):
        self.names['alpha'] = 'Approved Name'
        rows = {r['slug']: r for r in registry.build(BREEDS, RIGS, self.mapping, self.names)['creatures']}
        self.assertEqual(rows['alpha']['name'], 'Approved Name')

    def test_missing_rig_or_name_is_an_error(self):
        with self.assertRaises(ValueError):
            registry.build(BREEDS, RIGS[1:], self.mapping, self.names)
        del self.names['beta']
        with self.assertRaises(ValueError):
            registry.build(BREEDS, RIGS, self.mapping, self.names)

    def test_checked_in_file_is_current_and_agrees_with_breeds(self):
        breeds, rig_slugs, mapping = registry.load_inputs()
        names = json.load(open(registry.NAMES))
        text = registry.render(registry.build(breeds, rig_slugs, mapping, names))
        self.assertEqual(open(registry.OUT).read(), text)
        rows = {r['slug']: r for r in json.loads(text)['creatures']}
        for b in breeds:
            r = rows[b['id']]
            for ours, theirs in (('genus', 'genus'), ('rarity', 'rarity'), ('source', 'source'),
                                 ('lottery', 'lottery'), ('starter', 'starter'), ('pairsWith', 'pairsWith')):
                self.assertEqual(r[ours], b[theirs], (b['id'], ours))
        self.assertEqual(len(rows), len(rig_slugs))


if __name__ == '__main__':
    unittest.main()
