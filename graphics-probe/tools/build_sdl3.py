#!/usr/bin/env python3
"""Build the pinned Orbis SDL port against Controlify's exact upstream SDL revision."""
import sys
from pathlib import Path

_integration = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(_integration / 'graphics-probe/tools'))
from repositories import run_recipe
from sdl_controlify_source import (prepare_controlify_sdl_archive, transform_sdl_recipe,
                                   validate_controlify_exports)

run_recipe(
    'sdl-orbis',
    'build_sdl3.py',
    globals(),
    _integration,
    recipe_transform=transform_sdl_recipe,
)
