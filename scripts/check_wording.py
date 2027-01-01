"""Fails if a screen has text outside strings.xml, or if the text uses a word we avoid."""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

root = pathlib.Path(__file__).parent.parent
bad = []

# The table under "Words we avoid" in docs/WORDING.md: | avoid | use |
section = (root / "docs/WORDING.md").read_text().split("## Words we avoid", 1)[1].split("\n## ", 1)[0]
avoid = [tuple(c.strip() for c in row.strip("|").split("|")[:2])
         for row in section.splitlines() if row.startswith("|")][2:]

for path in sorted(p for app in ("app", "desktop") for p in (root / app / "src/main/res").glob("values*/strings*.xml")):
    for item in ET.parse(path).getroot().iter():
        if item.tag not in ("string", "item"):
            continue
        text = "".join(item.itertext())
        name = item.get("name") or item.get("quantity") or "item"
        for word, instead in avoid:
            if re.search(rf"\b{re.escape(word)}\b", text, re.I):
                bad.append(f'{path.relative_to(root)}: {name}: replace "{word}" with "{instead}".')
        for sentence in re.split(r"(?<=[.!?])\s+", text):
            if len(sentence.split()) > 25:
                bad.append(f"{path.relative_to(root)}: {name}: split this sentence. It has more than 25 words.")

# Text that a person sees: Text("..."), label = "...", contentDescription = "..." and similar.
visible = re.compile(r'(?:\bText\(\s*(?:text\s*=\s*)?|\b(?:contentDescription|label|title|placeholder|message)\s*=\s*)"([^"$]*[A-Za-z]{2,}[^"]*)"')
for path in sorted(p for folder in ("app/src/main/kotlin", "shared/src", "desktop/src/main") for p in (root / folder).rglob("*.kt")):
    if not any(part in path.as_posix() for part in ("/ui/", "/widget/", "/desktop/")):
        continue
    for number, line in enumerate(path.read_text().splitlines(), 1):
        if "wording:ignore" not in line and visible.search(line):
            bad.append(f"{path.relative_to(root)}:{number}: move this text to strings.xml.")
print("\n".join(bad))
sys.exit(1 if bad else 0)
