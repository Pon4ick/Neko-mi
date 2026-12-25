"""Check a proposed tree or the test reports produced by shared CI."""
import subprocess
import sys
from pathlib import Path
from xml.etree import ElementTree


REQUIRED = {
    'org.nekomanga.mi.backup.SourceBackupTest',
    'eu.kanade.tachiyomi.data.backup.BackupRestorerTest',
    'org.nekomanga.mi.backup.MihonImportTest',
    'org.nekomanga.mi.linking.TitleLinksTest',
    'org.nekomanga.data.extensions.ExtensionSourceTest',
    'org.nekomanga.data.extensions.ExtensionTrustTest',
    'org.nekomanga.mi.updates.UpdatePolicyTest',
    'org.nekomanga.mi.updates.PublicReleasesTest',
    'org.nekomanga.mi.NekoMigrationTest',
    'org.nekomanga.mi.LinkedRoomTest',
    'org.nekomanga.mi.TransferDatabaseTest',
}


REQUIRED_CASES = {
    ('org.nekomanga.mi.backup.SourceBackupTest', 'original envelope reads and writes identical shared bytes'),
    ('org.nekomanga.mi.backup.SourceBackupTest', 'source references round trip without claiming legacy IDs'),
    ('org.nekomanga.mi.backup.MihonImportTest', 'fullBackupRetainsMissingOwnerWithoutSigningIdentity'),
    ('org.nekomanga.mi.linking.TitleLinksTest', 'backupRebindsOnlySuccessfulOwners'),
    ('org.nekomanga.mi.NekoMigrationTest', 'legacyOwnershipAndProgressSurviveRoomMigration'),
    ('org.nekomanga.mi.TransferDatabaseTest', 'mihonExportSurvivesRetryUpgradeAndExplicitPairing'),
    ('org.nekomanga.mi.TransferDatabaseTest', 'rollbackRetryAndLinkedArchive'),
}


def verify_reports(suites):
    cases = REQUIRED_CASES.copy()
    missing = REQUIRED.copy()
    for suite in suites:
        for case in suite.iter('testcase'):
            name = case.get('classname')
            if name in REQUIRED:
                if any(case.find(tag) is not None for tag in ('failure', 'error', 'skipped')):
                    raise ValueError(f'Compatibility check did not pass: {name}')
                missing.discard(name)
                cases.discard((name, case.get('name')))
    if cases:
        raise ValueError(f'Missing required tests: {sorted(cases)}')
    if missing:
        raise ValueError(f'Missing compatibility results: {sorted(missing)}')


def guard_paths(fork, upstream):
    collisions = {p for p in fork & upstream if p.startswith('app/schemas/')}
    api = {p for p in upstream if '/tachiyomi/source/' in p or '/nekomanga/data/extensions/' in p
           or '/nekomanga/mi/' in p or p.startswith(('source-api/', 'source-local/'))}
    if any(p.endswith('/AppDatabase.kt') for p in upstream):
        raise ValueError('Review Room versions and migrations before integration')
    if collisions or api:
        raise ValueError(f'Review schema collisions {sorted(collisions)} and source API changes {sorted(api)}')


def git(*args):
    return subprocess.check_output(['git', *args], text=True).strip()


def inspect(candidate):
    upstream = git('rev-parse', 'FETCH_HEAD')
    head = git('rev-parse', 'HEAD')
    fork = head
    if candidate:
        fork, parent = git('show', '-s', '--format=%P', head).split()
        if parent != upstream:
            raise ValueError('Candidate does not contain the current upstream tip as second parent')
    base = git('merge-base', fork, upstream)
    print(f'base={base} fork={fork} upstream={upstream} checkout={head}', flush=True)
    if base == upstream:
        if candidate:
            raise ValueError('Already integrated')
        print('No upstream changes')
        return
    changes = [set(git('diff', '--no-renames', '--name-only', base, ref).splitlines())
               for ref in (fork, upstream)]
    print('Upstream paths:', *sorted(changes[1]), sep='\n')
    merge = subprocess.run(['git', 'merge-tree', '--write-tree', fork, upstream],
                           stdout=subprocess.PIPE, text=True)
    print(merge.stdout)
    guard_paths(*changes)
    merge.check_returncode()
    if candidate and merge.stdout.strip() != git('rev-parse', 'HEAD^{tree}'):
        raise ValueError('Candidate tree differs from clean integration')


if __name__ == '__main__':
    if sys.argv[1] == 'reports':
        root = Path('app/build')
        reports = list(root.glob('test-results/testStandardDebugUnitTest/TEST-*.xml'))
        reports.extend(root.glob('outputs/androidTest-results/connected/**/TEST-*.xml'))
        verify_reports(ElementTree.parse(path) for path in reports)
    else:
        inspect(sys.argv[1] == 'true')
