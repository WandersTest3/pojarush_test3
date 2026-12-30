#!/usr/bin/env bash
# Offline mock: replace only the approved first-reissue APKs, preserving the tag.
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/bin" "$tmp/apks"
printf 'new arm64 fixture\n' > "$tmp/apks/Peak-arm64-v8a-release.apk"
printf 'new v7a fixture\n' > "$tmp/apks/Peak-armeabi-v7a-release.apk"
printf '{"tag":"v1.0.1","reissue_existing_assets":true}\n' > "$tmp/manifest.json"
cat > "$tmp/bin/gh" <<'PY'
#!/usr/bin/env python3
import hashlib
import json
import os
import pathlib
import sys

root = pathlib.Path(os.environ['MOCK_ROOT'])
state_path = root / 'release.json'
state = json.loads(state_path.read_text())
args = sys.argv[1:]
with (root / 'calls.txt').open('a') as log:
    log.write(' '.join(a if a != os.environ.get('GH_TOKEN') else '[redacted]' for a in args) + '\n')
if args[:1] == ['api'] and '/git/ref/tags/v1.0.1' in args[1]:
    assert args[2:] == ['--jq', '.object.sha'], args
    print('342872e392006f903c958fee2dfb859ae3bba0b0')
elif args[:1] == ['api'] and '/releases/503513059' in args[1]:
    print(json.dumps(state))
elif args[:3] == ['release', 'edit', 'v1.0.1']:
    if '--draft' in args:
        state['draft'] = True
    elif '--draft=false' in args:
        assert all(x['digest'].startswith('sha256:') for x in state['assets'])
        state['draft'] = False
        state['prerelease'] = '--prerelease' in args
        state['name'] = args[args.index('--title') + 1]
        state['body'] = pathlib.Path(args[args.index('--notes-file') + 1]).read_text()
    else:
        raise AssertionError(args)
    state_path.write_text(json.dumps(state))
elif args[:3] == ['release', 'upload', 'v1.0.1']:
    assert state['draft'] is True, 'Must not upload while a mixed release is publicly visible'
    assert '--clobber' in args
    apk = pathlib.Path(args[3])
    payload = apk.read_bytes()
    replacement = {'id': 100000 + len(payload), 'name': apk.name,
                   'digest': 'sha256:' + hashlib.sha256(payload).hexdigest(), 'size': len(payload)}
    state['assets'] = [x for x in state['assets'] if x['name'] != apk.name] + [replacement]
    state_path.write_text(json.dumps(state))
else:
    raise AssertionError(args)
PY
chmod +x "$tmp/bin/gh"
cat > "$tmp/release.json" <<'JSON'
{"id":503513059,"tag_name":"v1.0.1","name":"Peak 1.0.1 Prerelease","draft":false,"prerelease":true,
 "target_commitish":"342872e392006f903c958fee2dfb859ae3bba0b0","assets":[
  {"id":972594241,"name":"Peak-arm64-v8a-release.apk","digest":"sha256:6e19f6ad339cae67bcf8e43c19abb17fd49789c6ce9ebe62f4b0389c54f102cd","size":89189409},
  {"id":972594773,"name":"Peak-armeabi-v7a-release.apk","digest":"sha256:865a3554c14e6b76eb401ebb87bc073e88631626e93d64baff52290d3f556acb","size":73416394}]}
JSON
export MOCK_ROOT="$tmp" RUNNER_TEMP="$tmp" GH_TOKEN='mock-not-real'
export GITHUB_REPOSITORY='kushaladhikari982648-lgtm/Peak'
export GITHUB_REF='refs/heads/arena/47959da6-peak' GITHUB_SERVER_URL='https://github.com'
export PATH="$tmp/bin:$PATH"
commit='0123456789abcdef0123456789abcdef01234567'
run='123456789'
cp "$tmp/release.json" "$tmp/initial-release.json"
# The first reissue's digest must not pass if someone replaced its asset ID.
python3 - <<'PY'
import json, os, pathlib
p = pathlib.Path(os.environ['MOCK_ROOT']) / 'release.json'
x = json.loads(p.read_text())
x['assets'][0]['id'] = 42
p.write_text(json.dumps(x))
PY
if bash tools/ci/reissue_prerelease_assets.sh \
  '1.0.1' "$commit" "$run" "$tmp/manifest.json" "$tmp/apks" >/dev/null 2>&1; then
  echo 'Unexpected old asset ID accepted' >&2
  exit 1
fi
[[ "$(grep -c '^release upload ' "$tmp/calls.txt" || true)" == '0' ]]
cp "$tmp/initial-release.json" "$tmp/release.json"
bash tools/ci/reissue_prerelease_assets.sh '1.0.1' "$commit" "$run" "$tmp/manifest.json" "$tmp/apks"
python3 - <<'PY'
import hashlib,json,os,pathlib
root=pathlib.Path(os.environ['MOCK_ROOT'])
release=json.loads((root/'release.json').read_text())
assert release['name']=='Peak 1.0.1 Prerelease' and release['prerelease'] and not release['draft']
assert '0123456789abcdef0123456789abcdef01234567' in release['body']
assert '123456789' in release['body'] and '342872e392006f903c958fee2dfb859ae3bba0b0' in release['body']
for asset in release['assets']:
    data=(root/'apks'/asset['name']).read_bytes()
    assert asset['digest']=='sha256:'+hashlib.sha256(data).hexdigest()
    assert asset['size']==len(data)
calls=(root/'calls.txt').read_text().splitlines()
assert 'release edit v1.0.1 --repo kushaladhikari982648-lgtm/Peak --draft' in calls
assert sum(x.startswith('release upload v1.0.1 ') for x in calls)==2
assert calls.index('release edit v1.0.1 --repo kushaladhikari982648-lgtm/Peak --draft') < next(i for i,x in enumerate(calls) if x.startswith('release upload '))
assert not any(x.startswith('release create ') for x in calls)
print('Follow-up replacement: two checked assets, draft-before-upload, tag preserved and provenance recorded.')
PY
# Rerunning the same vetted build must not overwrite a published asset again.
bash tools/ci/reissue_prerelease_assets.sh '1.0.1' "$commit" "$run" "$tmp/manifest.json" "$tmp/apks"
[[ "$(grep -c '^release upload ' "$tmp/calls.txt")" == '2' ]]
# A different branch must fail before touching the release.
if GITHUB_REF='refs/heads/other' bash tools/ci/reissue_prerelease_assets.sh \
  '1.0.1' "$commit" "$run" "$tmp/manifest.json" "$tmp/apks" >/dev/null 2>&1; then
  echo 'Wrong branch unexpectedly accepted' >&2
  exit 1
fi
# Resume a draft with one new APK and one old APK. Only the old one is uploaded.
python3 - <<'PY'
import json, os, pathlib
root = pathlib.Path(os.environ['MOCK_ROOT'])
new = json.loads((root / 'release.json').read_text())
old = json.loads((root / 'initial-release.json').read_text())
new['draft'] = True
new['assets'] = [next(a for a in new['assets'] if 'arm64' in a['name']),
                 next(a for a in old['assets'] if 'armeabi' in a['name'])]
(root / 'release.json').write_text(json.dumps(new))
PY
bash tools/ci/reissue_prerelease_assets.sh '1.0.1' "$commit" "$run" "$tmp/manifest.json" "$tmp/apks"
[[ "$(grep -c '^release upload ' "$tmp/calls.txt")" == '3' ]]
python3 - <<'PY'
import json, os, pathlib
root = pathlib.Path(os.environ['MOCK_ROOT'])
release = json.loads((root / 'release.json').read_text())
assert not release['draft'] and release['prerelease']
assert len(release['assets']) == 2
PY
# A stranger's asset replacement must be rejected, even if its name still matches.
python3 - <<'PY'
import json,os,pathlib
p=pathlib.Path(os.environ['MOCK_ROOT'])/'release.json'
x=json.loads(p.read_text()); x['assets'][0]['digest']='sha256:'+'0'*64
p.write_text(json.dumps(x))
PY
if bash tools/ci/reissue_prerelease_assets.sh \
  '1.0.1' "$commit" "$run" "$tmp/manifest.json" "$tmp/apks" >/dev/null 2>&1; then
  echo 'Unexpected release asset unexpectedly accepted' >&2
  exit 1
fi
[[ "$(grep -c '^release upload ' "$tmp/calls.txt")" == '3' ]]
printf 'Reissue safety tests passed\n'
