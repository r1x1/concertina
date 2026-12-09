#!/usr/bin/env python3
"""Build the probe using the same verified Ghostty sources as the app."""
import subprocess
import sys
from pathlib import Path

helper = Path(__file__).resolve().parents[2] / "scripts/build_native.py"
subprocess.run([sys.executable, str(helper), "--ghostty-only", "host", *sys.argv[1:]], check=True)
