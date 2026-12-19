"""Directory parsing, grade association and packaged snapshot invariants."""
import json
from pathlib import Path
import runpy
from urllib.parse import urlparse

root = Path(__file__).resolve().parents[1]
parser = runpy.run_path(str(root / 'providers.py'))
scores = parser['grades']('## One / Two\n### Score: 17/18\n## Three\n## Score: 15/18\n## Bad\n## Score: 19/18\n')
assert scores == {'one':17,'two':17,'three':15}
page = '''<h3 id="stream-aggregators">Sites</h3>
<li><a href="https://one.tv/">One</a>, <a href="https://mirror.tv/">2</a> - <a href="https://chat.tv/">Chat</a></li>
<li><a href="https://one.tv/">Duplicate</a> or <a href="http://two.tv/">Two</a></li>
<li><a href="https://127.0.0.1/">Three</a></li>
<h3 id="other">Other</h3><li><a href="https://three.tv/">Three</a></li><h2 id="end">End</h2>'''
rows = list(parser['directory'](page, scores))
assert [row['name'] for row in rows] == ['One','One 2']
assert rows[0]['score']==17 and 'score' not in rows[1]
rows = json.loads((root/'assets/providers.json').read_text())
assert len({urlparse(row['url']).hostname for row in rows}) == len(rows)
assert all(row['url'].startswith('https://') and 0 <= row.get('score',0) <= 18 for row in rows)
print(len(rows),'listings;',sum('score' in row for row in rows),'FMHY grades')
