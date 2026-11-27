import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('gate', Path(__file__).with_name('android_build_gate.py'))
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)

class HookTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name) / 'project'
        self.root.mkdir()
        self.state_home = Path(self.temp.name) / 'state'
        (self.root / 'android').mkdir()
        (self.root / 'android/gradlew').write_text('')
        (self.root / 'scripts').mkdir()
        (self.root / gate.CONFIG).write_text(json.dumps({'source_globs':['android/**', 'shared/**']}))
        (self.root / 'android/Main.kt').write_text('original')
        self.verifier = self.enterContext(patch.object(gate, 'verify', side_effect=ValueError('No successful debug AND release build receipt')))
    def run_hook(self, event, prompt=''):
        return gate.hook({'cwd':str(self.root),'session_id':'test','hook_event_name':event,'prompt':prompt}, self.state_home)
    def start(self): self.run_hook('UserPromptSubmit', 'Improve the cleanup review')
    def test_document_and_unrelated_app_do_not_build(self):
        self.start()
        (self.root/'docs').mkdir(); (self.root/'docs/review.md').write_text('updated')
        (self.root/'web').mkdir(); (self.root/'web/app.ts').write_text('updated')
        self.assertEqual({}, self.run_hook('Stop')); self.verifier.assert_not_called()
    def test_prompts_never_arm_without_source_changes(self):
        for text in ['rebuild Android APKs', 'Do not rebuild Android', '<hook_prompt>'+gate.CONTINUATION+' Run build --project here</hook_prompt>', 'AGENTS.md: rebuild debug and release after edits']:
            self.run_hook('UserPromptSubmit', text)
            self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()
    def test_legacy_latch_clears_if_unchanged(self):
        self.start(); path=next(self.state_home.glob('*.json')); s=json.loads(path.read_text()); s['required_after']=999; path.write_text(json.dumps(s))
        self.assertEqual({},self.run_hook('Stop')); self.assertEqual(0,json.loads(path.read_text())['required_after']); self.verifier.assert_not_called()
    def test_android_edit_requests_one_retry_then_reports_unresolved(self):
        self.start(); (self.root/'android/Main.kt').write_text('changed')
        self.assertEqual('block',self.run_hook('Stop')['decision'])
        self.run_hook('UserPromptSubmit', '<hook_prompt>'+gate.CONTINUATION+'</hook_prompt>')
        self.assertIs(False,self.run_hook('Stop')['continue'])
    def test_shared_edit_blocks(self):
        self.start(); (self.root/'shared').mkdir(); (self.root/'shared/core.go').write_text('changed')
        self.assertEqual('block',self.run_hook('Stop')['decision'])
    def test_deletion_blocks(self):
        self.start(); (self.root/'android/Main.kt').unlink()
        self.assertEqual('block',self.run_hook('Stop')['decision'])
    def test_restoring_original_inputs_clears_gate(self):
        self.start(); (self.root/'android/Main.kt').write_text('changed'); self.run_hook('Stop')
        (self.root/'android/Main.kt').write_text('original'); self.assertEqual({},self.run_hook('Stop'))
    def test_skip_does_not_hide_subsequent_edits(self):
        self.run_hook('UserPromptSubmit','Do not rebuild')
        self.assertEqual({},self.run_hook('Stop'))
        (self.root/'android/Main.kt').write_text('later change')
        self.assertEqual('block',self.run_hook('Stop')['decision'])
    def test_legacy_fingerprint_does_not_trigger_build_on_upgrade(self):
        self.start()
        path = next(self.state_home.glob('*.json'))
        path.write_text(json.dumps({'baseline': 'old-scope-fingerprint',
                                    'required_after': 123, 'observed_at': 100}))
        self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()
        self.assertEqual(gate.STATE_VERSION, json.loads(path.read_text())['version'])
        (self.root/'android/Main.kt').write_text('real edit after migration')
        self.assertEqual('block', self.run_hook('Stop')['decision'])

    def test_new_task_does_not_inherit_unfinished_build(self):
        self.start()
        (self.root/'android/Main.kt').write_text('previous task')
        self.assertEqual('block', self.run_hook('Stop')['decision'])
        self.verifier.reset_mock()
        self.assertEqual({}, self.run_hook('UserPromptSubmit', 'Update documentation'))
        self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()

    def test_preexisting_dirty_inputs_do_not_trigger_build(self):
        (self.root/'android/Main.kt').write_text('preexisting')
        self.start()
        self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()

    def test_tests_and_android_documentation_do_not_trigger_build(self):
        self.start()
        for name in ['android/src/test/Test.kt', 'android/src/androidTest/Test.kt',
                     'android/README.md', 'shared/core_test.go']:
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text('test or documentation')
        self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()

    def test_unconfigured_project_does_not_guess_dependency_scope(self):
        (self.root / gate.CONFIG).unlink()
        (self.root/'android/AndroidManifest.xml').write_text('manifest')
        self.start()
        (self.root/'android/Main.kt').write_text('changed')
        self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()

    def test_excluded_platform_does_not_trigger_build(self):
        (self.root/gate.CONFIG).write_text(json.dumps({
            'source_globs': ['android/**', 'shared/**'],
            'exclude_globs': ['shared/desktop/**']}))
        self.start()
        path = self.root/'shared/desktop/App.kt'
        path.parent.mkdir(parents=True)
        path.write_text('desktop only')
        self.assertEqual({}, self.run_hook('Stop'))
        self.verifier.assert_not_called()

    def test_verified_build_advances_baseline(self):
        self.start(); (self.root/'android/Main.kt').write_text('changed')
        self.verifier.side_effect=None; self.verifier.return_value={}
        self.assertEqual({},self.run_hook('Stop')); self.verifier.assert_called_once()
        self.verifier.reset_mock(); self.assertEqual({},self.run_hook('Stop')); self.verifier.assert_not_called()
        (self.root/'android/Main.kt').write_text('another change'); self.verifier.side_effect=ValueError('stale')
        self.assertEqual('block',self.run_hook('Stop')['decision'])

if __name__ == '__main__': unittest.main()
