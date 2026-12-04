"""Tests for the Controlify-compatible SDL source pin and recipe adaptation."""
import hashlib
import importlib.util
import subprocess
import tarfile
import tempfile
import unittest
from pathlib import Path


TOOL = Path(__file__).resolve().parents[1] / "tools/sdl_controlify_source.py"
SPEC = importlib.util.spec_from_file_location("sdl_controlify_source", TOOL)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class ControlifySdlSourceTests(unittest.TestCase):
    def git(self, directory, *arguments):
        return subprocess.check_output(
            ["git", *map(str, arguments)], cwd=directory, text=True
        ).strip()

    def test_exact_commit_is_archived_with_integrity_metadata(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            repository = root / "source"
            repository.mkdir()
            self.git(repository, "init", "--quiet")
            self.git(repository, "config", "user.name", "SDL test")
            self.git(repository, "config", "user.email", "sdl-test@example.invalid")
            (repository / "include").mkdir()
            (repository / "include/version.txt").write_text("pinned SDL test tree\n")
            self.git(repository, "add", ".")
            self.git(repository, "commit", "-m", "Test SDL source")
            revision = self.git(repository, "rev-parse", "HEAD")

            downloads = root / "downloads"
            metadata = MODULE.prepare_controlify_sdl_archive(
                downloads, repository=str(repository), revision=revision
            )
            archive = downloads / metadata["filename"]

            self.assertEqual(metadata["version"], "controlify-" + revision[:12])
            self.assertEqual(metadata["sha256"], hashlib.sha256(archive.read_bytes()).hexdigest())
            self.assertRegex(metadata["sha256"], r"^[0-9a-f]{64}$")
            with tarfile.open(archive, "r:") as source:
                members = source.getnames()
                self.assertIn(
                    f"SDL3-{revision[:12]}/include/version.txt", members
                )
                extracted = source.extractfile(
                    f"SDL3-{revision[:12]}/include/version.txt"
                )
                self.assertEqual(extracted.read().decode(), "pinned SDL test tree\n")

    def test_rejects_invalid_revision_before_fetch(self):
        with tempfile.TemporaryDirectory() as temporary:
            with self.assertRaisesRegex(ValueError, "full 40-character commit SHA"):
                MODULE.prepare_controlify_sdl_archive(
                    Path(temporary), repository="unused", revision="not-a-commit"
                )

    def test_recipe_transform_pins_source_and_requires_controlify_symbols(self):
        recipe = """    arguments = parser.parse_args()
    stamp = (orbis_prx.stamp_recipe(Stamp(out, 'sdl3'), tools)
             .files(Path(__file__), Path(pinned_archive.__file__), HERE / 'PORT-PROVENANCE.json',
                    HERE / 'orbis_sdl_gamepad.c')
             .value('cmake', cmake_version)
             .value('arguments', vars(arguments)))
    source = pinned_archive.extract(pinned_archive.archive(UPSTREAM, Path(arguments.downloads), arguments.fetch),
                                   out / 'sources')
    summary = {'sdl3': UPSTREAM['version'], 'source_sha256': UPSTREAM['sha256'], 'reference_functions': len(required), 'options': OPTIONS, 'module': audit}
    audit, _ = orbis_prx.audit(elf, allowed_needed=('libkernel.so',), jni_prefix=None, jni_count=None,
                               require_onload=False, required_c_exports=(required or ('SDL_Init', 'SDL_AttachVirtualJoystick')) + ('orbis_sdl_gamepad_update', 'orbis_sdl_gamepad_id'))
    audit['prx'] = str(orbis_prx.fself(tools, elf, arguments.paid))
"""
        result = MODULE.transform_sdl_recipe(recipe)
        compile('def main():\n' + result, '<transformed-sdl-recipe>', 'exec')

        self.assertIn(
            "controlify_upstream = prepare_controlify_sdl_archive(Path(arguments.downloads))",
            result,
        )
        self.assertIn(
            "pinned_archive.archive(controlify_upstream, Path(arguments.downloads), arguments.fetch)",
            result,
        )
        self.assertIn(".value('upstream', controlify_upstream)", result)
        self.assertIn("Path(prepare_controlify_sdl_archive.__code__.co_filename)", result)
        self.assertIn("summary = {'sdl3': controlify_upstream['version'], 'source_sha256': controlify_upstream['sha256'],", result)
        for symbol in MODULE.CONTROLIFY_REQUIRED_SYMBOLS:
            self.assertIn(repr(symbol), result)
        self.assertIn("validate_controlify_exports(controlify_symbol_table)", result)
        self.assertIn("'orbis_sdl_gamepad_update', 'orbis_sdl_gamepad_id'", result)


    def test_controlify_exports_must_be_global_default_functions(self):
        rows = []
        for index, name in enumerate(MODULE.CONTROLIFY_REQUIRED_SYMBOLS, start=1):
            rows.append(
                f"  {index}: 0000000000010000 32 FUNC GLOBAL DEFAULT 12 {name}"
            )
        self.assertEqual(
            MODULE.validate_controlify_exports("\n".join(rows)),
            MODULE.CONTROLIFY_REQUIRED_SYMBOLS,
        )

    def test_controlify_export_audit_rejects_hidden_and_non_function_symbols(self):
        rows = []
        for index, name in enumerate(MODULE.CONTROLIFY_REQUIRED_SYMBOLS, start=1):
            visibility = "HIDDEN" if name == "SDL_GetNumProperties" else "DEFAULT"
            symbol_type = "OBJECT" if name == "SDL_GetAudioDeviceProperties" else "FUNC"
            rows.append(
                f"  {index}: 0000000000010000 32 {symbol_type} GLOBAL {visibility} 12 {name}"
            )
        with self.assertRaisesRegex(ValueError, "not dynamically visible"):
            MODULE.validate_controlify_exports("\n".join(rows))

    def test_recipe_transform_rejects_unexpected_upstream_recipe(self):
        with self.assertRaisesRegex(ValueError, "build recipe changed"):
            MODULE.transform_sdl_recipe("arguments = parser.parse_args()\n")


if __name__ == "__main__":
    unittest.main()
