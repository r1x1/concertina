#!/usr/bin/env python3
"""Build the host Ghostty library for the probe viewer and its tests."""
import subprocess
import sys
from pathlib import Path

helper = Path(__file__).resolve().parents[2] / "scripts/build_native.py"
subprocess.run([sys.executable, str(helper), "--ghostty-only", "host", *sys.argv[1:]], check=True)
