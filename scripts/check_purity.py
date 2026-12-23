"""Fails if a pure module reads files, clocks or random values, or uses Android."""
import pathlib
import re
import sys

BANNED = {
    r"\bandroidx?\.": "Android",
    r"\bjava\.(io|nio|net)\b": "files or network",
    r"\bjava\.util\.concurrent\b|\bThread\b|\bkotlinx\.coroutines\b": "threads",
    r"\.now\(|\bSystem\.|\bClock\.system|\bInstant\.now|\bZoneId\.systemDefault": "a clock or the system",
    r"\bRandom\b|\bUUID\.random": "random values",
    r"\bprintln\(": "output",
}
root = pathlib.Path(__file__).parent.parent
bad = []
for module in ("liborgzly", "core"):
    for path in sorted((root / module / "src/main").rglob("*.kt")):
        for number, line in enumerate(path.read_text().splitlines(), 1):
            code = re.sub(r'"(?:\\.|[^"\\])*"', '""', line.split("//")[0])
            if code.lstrip().startswith("*"):
                continue
            for pattern, what in BANNED.items():
                if re.search(pattern, code):
                    bad.append(f"{path.relative_to(root)}:{number}: uses {what}. Pass it in from :app.")
print("\n".join(bad))
sys.exit(1 if bad else 0)
