"""Core 30.11b: a static check of the HTML the module and the NPC windows send to the Interlude client.

The client (measured, see AiPanel.face):
  - fills every table that has a bgcolor with a light grey see-through band;
  - draws a button's texture in its own size and never stretches it: smallbutton1 49 x 23, smallbutton2 66 x 21,
    bigbutton 96 x 23, bigbutton3 136 x 23 (L2UI_CH3.utx, alpha of mip 0).
Checked in src/aibots/*.java, src/datapack/**/*.htm and src/datapack/scripts/custom/*/*.java:
  1. no bgcolor outside comments;
  2. every button with one of those textures is declared in the texture's own size (bigbutton2 - the Market's tabs - is left alone);
  3. a table cell with a literal-label button is at least as wide as the button of that label.
Usage (from the repository root): python tools/html_layout_test/check_layout.py     exit 1 on a problem.
"""
import glob
import io
import re
import sys

NATIVE = {"smallbutton1": (49, 23), "smallbutton2": (66, 21), "bigbutton": (96, 23), "bigbutton3": (136, 23)}
SKIP = {"bigbutton2"}
BUTTON = re.compile(r'width=(\d+) height=(\d+)[^<>]{0,6}back=\\?"L2UI_[cC][hH]3\.\w+\\?" fore=\\?"L2UI_[cC][hH]3\.(\w+?)(?:_down|_over)?\\?"')
CELL_CALL = re.compile(r'<td width=(\d+)>"\)\.append\(a?btn\("([^"]+)"')
CELL_RAW = re.compile(r'<td width=(\d+)[^>]*><button value=\\?"([^"\\]+)\\?"')
GRID_CELL = re.compile(r'<td width=(\d+)[^>]*><button value="([^"]+)" action="[^"]*" width=(\d+)')


def face_width(label):
    letters = len(label.strip())
    return 49 if letters <= 3 else 66 if letters <= 10 else 96 if letters <= 15 else 136


files = sorted(glob.glob("src/aibots/*.java") + glob.glob("src/datapack/**/*.htm", recursive=True) + glob.glob("src/datapack/scripts/custom/*/*.java"))
checked = 0
problems = []
for path in files:
    shown = path.replace("\\", "/")
    is_html = shown.endswith(".htm")
    for number, line in enumerate(io.open(path, encoding="utf-8").read().split("\n"), 1):
        code = line.lstrip()
        if not is_html and code.startswith(("*", "//", "/*")):
            continue
        if "bgcolor" in line:
            problems.append(f"{shown}:{number}: bgcolor (the client draws a grey band)")
        for width, height, texture in BUTTON.findall(line):
            if texture in SKIP:
                continue
            checked += 1
            if texture not in NATIVE:
                problems.append(f"{shown}:{number}: button texture {texture} has no measured size")
            elif (int(width), int(height)) != NATIVE[texture]:
                problems.append(f"{shown}:{number}: {texture} declared {width} x {height}, drawn {NATIVE[texture][0]} x {NATIVE[texture][1]}")
        for cell, label in CELL_CALL.findall(line) + CELL_RAW.findall(line):
            checked += 1
            if face_width(label) > int(cell):
                problems.append(f"{shown}:{number}: the cell is {cell} wide, the button '{label}' is {face_width(label)}")
        if is_html:
            for cell, label, width in GRID_CELL.findall(line):
                checked += 1
                if int(width) > int(cell):
                    problems.append(f"{shown}:{number}: the cell is {cell} wide, the button '{label}' is {width}")
                if len(label) * 5.6 > int(width) - 6:
                    problems.append(f"{shown}:{number}: the label '{label}' is too long for a {width} px button")

for problem in problems:
    print("FAIL " + problem)
print(f"layout check: {len(files)} files, {checked} checks, {len(problems)} problems")
sys.exit(1 if problems or not checked else 0)
