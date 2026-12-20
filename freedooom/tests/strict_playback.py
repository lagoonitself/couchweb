"""Opt-in TV-profile smoke test. Run from freedooom after bash tests/run.sh.

    uv run --with av python3 tests/strict_playback.py tt34515768 tt8178634
    uv run --with av python3 tests/strict_playback.py --all
"""
import csv
import json
import re
import ssl
import subprocess
import sys
from pathlib import Path


def telugu(stream):
    fields = {k.lower(): v.strip().lower() for k, v in stream.metadata.items()}
    tag = re.split('[-_]', fields.get('language', ''))[0]
    if tag not in ('', 'und', 'original', 'default'):
        return tag in ('te', 'tel', 'telugu')
    label = ' '.join(fields.get(key, '') for key in ('title', 'name', 'handler_name'))
    return bool(re.search(r'\b(tel|telugu)\b', label) or 'తెలుగు' in label) and not re.search(
        r'\b(hindi|tamil|english|malayalam|kannada|hin|tam|eng|mal|kan)\b', label)


def decode_pair(container, video, audio, start, target):
    if target:
        container.seek(round((start + target) * 1_000_000), backward=True)
    timestamps = {}
    for n, packet in enumerate(container.demux([video, audio])):
        if n >= 1400:
            break
        kind = packet.stream.type
        if kind in timestamps:
            continue
        for frame in packet.decode():
            if frame.time is None:
                continue
            if kind == 'video':
                if frame.height < 1080 and (frame.width < 1900 or frame.height <= 720):
                    raise ValueError('below HD')
            elif not frame.samples:
                continue
            timestamps[kind] = round(frame.time - start, 3)
            break
        if len(timestamps) == 2:
            break
    return timestamps


def sample(minutes):
    import av
    av.logging.set_level(av.logging.PANIC)
    url = sys.stdin.readline().strip()
    headers = '\r\n'.join(sys.stdin.read().splitlines())
    options = dict(protocol_whitelist='https,http,tls,tcp,crypto', rw_timeout='18000000',
                   probesize='4000000', analyzeduration='4000000')
    ca_file = ssl.get_default_verify_paths().cafile
    if ca_file:
        options["ca_file"] = ca_file
    if headers:
        options['headers'] = headers + '\r\n'
    with av.open(url, options=options, timeout=(10, 18)) as container:
        video = max((s for s in container.streams.video if not s.disposition & av.stream.Disposition.attached_pic),
                    key=lambda s: s.width * s.height, default=None)
        audio = max((s for s in container.streams.audio if telugu(s)
                     and s.name in ('aac', 'ac3', 'eac3', 'ac4', 'flac', 'mp3', 'opus', 'vorbis')),
                    key=lambda s: ('commentary' not in s.metadata.get('title', '').lower(),
                                   s.channels or 0, s.bit_rate or 0), default=None)
        if video is None or audio is None or not container.duration:
            print('  Missing video, supported Telugu audio or duration')
            return False
        video.thread_count = 3
        duration = container.duration / 1e6
        start = (container.start_time or 0) / 1e6
        if abs(minutes - duration / 60) > max(10, minutes * .12):
            print('  Runtime needs review')
            return False
        print(f'  {video.width}×{video.height} · Telugu {audio.name} {audio.channels}ch', flush=True)
        for target in (0, duration / 2, duration / 6):
            pair = decode_pair(container, video, audio, start, target)
            print('  Target', round(target, 2), json.dumps(pair), flush=True)
            if len(pair) < 2 or any(abs(value - target) > 30 for value in pair.values()):
                return False
        return True


def main(ids):
    with Path('tests/telugu-strict.csv').open(encoding='utf-8') as source:
        rows = {r['imdb_id']: r for r in csv.DictReader(source)}
    if ids == ['--all']:
        ids = list(rows)
    if not ids or any(i not in rows for i in ids):
        sys.exit('Provide IMDb IDs from tests/telugu-strict.csv or --all')
    import av  # Check before starting any network requests.
    columns = ('imdb_id', 'tmdb_id', 'title', 'year', 'runtime_min', 'original_language')
    tsv = ''.join('\t'.join(rows[i][key] for key in columns) + '\n' for i in dict.fromkeys(ids))
    result = subprocess.run(['java', '-cp', 'build/checks', 'com.freedooom.tv.StrictPlayback', sys.executable],
                            input=tsv, text=True)
    return result.returncode


if __name__ == '__main__':
    if sys.argv[1:2] == ['--sample']:
        try:
            sys.exit(0 if sample(int(sys.argv[2])) else 1)
        except Exception as error:
            # Decoder exceptions can include a signed URL in their message.
            print('  Decode failed ·', type(error).__name__)
            sys.exit(1)
    sys.exit(main(sys.argv[1:]))
