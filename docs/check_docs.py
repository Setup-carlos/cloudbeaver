"""Check local inline links and architecture assets with Python 3.9+."""
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import unquote, urlsplit

docs = Path(__file__).resolve().parent
root = docs.parent
errors = []
links = 0
for page in sorted(docs.rglob("*.md")):
    fence = None
    for number, line in enumerate(page.read_text(encoding="utf-8").splitlines(), 1):
        marker = line.lstrip()[:3]
        if marker in ("```", "~~~"):
            if fence is None:
                fence = marker
            elif marker == fence:
                fence = None
            continue
        if fence:
            continue
        for target in re.findall(r"\]\(([^)\s]+)\)", line):
            url = urlsplit(target)
            if url.scheme or url.netloc or not url.path:
                continue
            links += 1
            path = (page.parent / unquote(url.path)).resolve()
            if not path.is_relative_to(root) or not path.exists():
                errors.append(f"{page.relative_to(root)}:{number} missing {target}")

diagrams = docs / "diagrams"
for svg in docs.rglob("*.svg"):
    try:
        if ET.parse(svg).getroot().tag != "{http://www.w3.org/2000/svg}svg":
            errors.append(f"{svg.name} invalid SVG root")
    except ET.ParseError as exc:
        errors.append(f"{svg.name} {exc}")

source = json.loads((diagrams / "candidate.json").read_text(encoding="utf-8"))
drawing = (diagrams / "cloudbeaver.svg").read_text(encoding="utf-8")
for item in source["components"] + source["connections"]:
    if item["label"] not in drawing:
        errors.append(f"cloudbeaver.svg missing {item['label']}")
print(f"{links} local link occurrences, {len(errors)} errors")
if errors:
    sys.exit("\n".join(errors))
