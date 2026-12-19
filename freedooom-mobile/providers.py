"""Print a reviewable directory snapshot. Never enable a playback adapter from a feed."""
import html
import json
import re
import sys
from pathlib import Path


SECTIONS = {
    'stream-aggregators': 'Aggregators',
    'p-stream-forks': 'P-Stream',
    'dedicated-server': 'Dedicated',
    'multi-server': 'Multi-server',
}


def key(name):
    return re.sub('[^a-z0-9]', '', name.casefold())


def grades(markdown):
    scores = {}
    # Some entries use ## for both the site and score, others use ###.
    for match in re.finditer(r'^##[ \t]+([^\n]+)\n#+[ \t]+Score:?[ \t]+(\d+)/18\s*$', markdown, re.M):
        score = int(match[2])
        if score <= 18:
            for site in match[1].split(' / '):
                scores[key(site)] = score
    return scores


def directory(page, scores):
    seen = set()
    for section in re.finditer(r'<h3 id="([^"]+)"[^>]*>.*?</h3>(.*?)(?=<h[23] )', page, re.S):
        category = SECTIONS.get(section[1])
        if not category:
            continue
        for row in re.findall(r'<li\b[^>]*>(.*?)</li>', section[2], re.S):
            # Links after the description separator include chats, tools and guides.
            name = ''
            for url, label in re.findall(r'<a\b[^>]*href="([^"]+)"[^>]*>(.*?)</a>', row.split(' - ', 1)[0], re.S):
                label = html.unescape(re.sub('<[^>]+>', '', label)).replace('\u2060', '').strip()
                if not label.isdecimal():
                    name = label
                if not name or name == 'Streaming CSE':
                    continue
                link = re.fullmatch(r'https://((?:[a-z0-9-]+\.)+[a-z]{2,})(/[a-zA-Z0-9_/#-]*)?', url)
                if not link or link[1] in seen:
                    continue
                seen.add(link[1])
                row_name = name if not label.isdecimal() else f'{name} {label}'
                item = dict(name='Cno Beta' if row_name == 'Beta' else row_name, url=url, group=category)
                # Don't transfer a grade to an unreviewed mirror or similarly named site.
                score = scores.get(key(item['name']))
                if score is None and link[1] == 'cno.to':
                    score = scores.get(key(link[1]))
                if score is not None:
                    item['score'] = score
                yield item


if __name__ == '__main__':
    scores = grades(Path(sys.argv[2]).read_text())
    if len(scores) < 80:
        sys.exit('Incomplete grading page; keep the previous snapshot.')
    rows = list(directory(Path(sys.argv[1]).read_text(), scores))
    if set(row['group'] for row in rows) != set(SECTIONS.values()) or len(rows) < 100:
        sys.exit('Incomplete movie directory; keep the previous snapshot.')
    print('[\n' + ',\n'.join('  ' + json.dumps(row) for row in rows) + '\n]')
