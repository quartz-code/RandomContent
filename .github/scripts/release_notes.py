"""Read the same notes shown on the phone."""
import re
from xml.etree import ElementTree

root = ElementTree.parse("app/src/main/res/values/metrolist_strings.xml")
notes = root.findall("./string-array[@name='pulse_release_notes']/item")
if not notes:
    raise SystemExit("Missing Pulse release notes")
print("### Что нового")
print("<!-- notes -->")
for note in notes:
    text = (note.text or "").strip()
    if len(re.findall(r"[А-Яа-яЁё]+", text)) < 3:
        raise SystemExit("Опишите на русском, что изменилось для пользователя")
    print(f"- {text}")
print("<!-- /notes -->")
