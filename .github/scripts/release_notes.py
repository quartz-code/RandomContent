"""Read the same notes shown on the phone."""
from xml.etree import ElementTree

root = ElementTree.parse("app/src/main/res/values/metrolist_strings.xml")
notes = root.findall("./string-array[@name='pulse_release_notes']/item")
if not notes:
    raise SystemExit("Missing Pulse release notes")
print("<!-- notes -->")
for note in notes:
    print(f"- {note.text.strip()}")
print("<!-- /notes -->")
