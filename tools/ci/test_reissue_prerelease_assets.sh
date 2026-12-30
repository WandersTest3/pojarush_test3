#!/usr/bin/env bash
# Offline mock: reissue only the two approved assets and preserve the existing tag.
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
    replacement = {'name': apk.name, 'digest': 'sha256:' + hashlib.sha256(payload).hexdigest(),
                   'size': len(payload)}
    state['assets'] = [x for x in state['assets'] if x['name'] != apk.name] + [replacement]
    state_path.write_text(json.dumps(state))
else:
    raise AssertionError(args)
PY
chmod +x "$tmp/bin/gh"
cat > "$tmp/release.json" <<'JSON'
{"id":503513059,"tag_name":"v1.0.1","name":"Peak 1.0.1","draft":false,"prerelease":true,
 "target_commitish":"342872e392006f903c958fee2dfb859ae3bba0b0","assets":[
  {"name":"Peak-arm64-v8a-release.apk","digest":"sha256:e3de200f0e89e90f8c2408e8b0339b49817a7f591d2a9faa5e38b35bea14409d","size":89182421},
  {"name":"Peak-armeabi-v7a-release.apk","digest":"sha256:10f1a3b4eddfd1ce1580d5c3eb8bc5a8901b531447e5d4bf16cd2007b69142aa","size":73409402}]}
JSON
export MOCK_ROOT="$tmp" RUNNER_TEMP="$tmp" GH_TOKEN='mock-not-real'
export GITHUB_REPOSITORY='kushaladhikari982648-lgtm/Peak'
export GITHUB_REF='refs/heads/arena/47959da6-peak' GITHUB_SERVER_URL='https://github.com'
export PATH="$tmp/bin:$PATH"
commit='0123456789abcdef0123456789abcdef01234567'
run='123456789'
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
print('First reissue: two checked assets, draft-before-upload, tag preserved and provenance recorded.')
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
[[ "$(grep -c '^release upload ' "$tmp/calls.txt")" == '2' ]]
printf 'Reissue safety tests passed\n'
