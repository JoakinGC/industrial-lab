#!/usr/bin/env python3
"""Shrinks screenshots in place by reducing them to a palette of 256 colours.

The panels have flat colours, so the difference is not visible. The screenshot specs call this;
without Pillow it only warns, and the files stay as they are.
"""
import sys

try:
    from PIL import Image
except ImportError:
    print("Pillow is not installed: screenshots left unoptimized", file=sys.stderr)
    sys.exit(0)

for path in sys.argv[1:]:
    with Image.open(path) as image:
        if image.mode == "P":
            continue
        # No dithering: it would add noise to flat areas, and take more space.
        small = image.convert("RGB").quantize(colors=256, method=Image.MEDIANCUT, dither=Image.NONE)
    small.save(path, optimize=True)
