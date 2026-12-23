"""Short summary of failing host tests."""
import glob, re, html
n = bad = 0
for f in sorted(glob.glob('app/build/test-results/testDebugUnitTest/*.xml')):
    s = open(f, encoding='utf-8').read()
    for m in re.finditer(r'<testcase name="([^"]+)"[^>]*?time="([^"]+)"(/>|>(.*?)</testcase>)', s, re.S):
        n += 1
        if m[4] and '<failure' in m[4]:
            bad += 1; t = html.unescape(m[4]); print('FAIL', f.split('TEST-dev.typemore.ime.')[-1][:-4], m[1]); print('   ', re.search(r'message="(.{0,300})', m[4], re.S)[1].split('\n')[0] if 'message="' in m[4] else ''); print('\n'.join('    ' + l.strip() for l in t.split('\n') if re.search(r'at dev\.typemore|Caused by', l))[:1300])
print(f'{n - bad}/{n} passed')
