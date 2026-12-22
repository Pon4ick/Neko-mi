import unittest
from subprocess import CalledProcessError
from unittest.mock import patch
from xml.etree import ElementTree as ET

from check_candidate import REQUIRED, REQUIRED_CASES, guard_paths, inspect, verify_reports


class CandidateTests(unittest.TestCase):
    def test_collisions_and_api_changes_require_review(self):
        schema = {'app/schemas/db/49.json'}
        guard_paths(schema, {'app/schemas/db/50.json'})
        with self.assertRaises(ValueError):
            guard_paths(schema, schema)
        with self.assertRaises(ValueError):
            guard_paths(set(), {'app/src/main/java/eu/kanade/tachiyomi/source/Source.kt'})

    def test_missing_failed_and_skipped_checks_block(self):
        suite = ET.Element('testsuite')
        for name in REQUIRED:
            case = ET.SubElement(suite, 'testcase', classname=name)
        with self.assertRaises(ValueError):
            verify_reports([suite])
        for name, method in REQUIRED_CASES:
            case = ET.SubElement(suite, 'testcase', classname=name, name=method)
        verify_reports([suite])
        for tag in ('failure', 'error', 'skipped'):
            failure = ET.SubElement(case, tag)
            with self.assertRaises(ValueError):
                verify_reports([suite])
            case.remove(failure)
        suite.remove(case)
        with self.assertRaises(ValueError):
            verify_reports([suite])

    @patch('check_candidate.subprocess.run')
    @patch('check_candidate.git', side_effect=['up', 'head', 'base', '', ''])
    def test_conflict_blocks_scan(self, git, run):
        run.return_value.stdout = 'conflict'
        run.return_value.check_returncode.side_effect = CalledProcessError(1, 'merge-tree')
        with self.assertRaises(CalledProcessError):
            inspect(False)

    @patch('check_candidate.git', side_effect=['up', 'head', 'fork stale'])
    def test_stale_candidate(self, git):
        with self.assertRaises(ValueError):
            inspect(True)

    @patch('check_candidate.subprocess.run')
    @patch('check_candidate.git', side_effect=['up', 'head', 'fork up', 'base', '', '', 'other'])
    def test_different_tree(self, git, run):
        run.return_value.stdout = 'tree'
        with self.assertRaises(ValueError):
            inspect(True)


if __name__ == '__main__':
    unittest.main()
