import assert from 'node:assert/strict';
import test from 'node:test';
import { nextVersion, upstreamVersion } from './ex-version.mjs';

const base = '1.4.2';
const release = tag_name => ({ tag_name });

test('reads only the upstream version, ignoring the Ex suffix', () => {
    assert.equal(upstreamVersion(' versionNameSuffix = "-ex.dev"\r\n versionName = "1.5.0"'), '1.5.0');
    assert.throws(() => upstreamVersion('versionName = "preview"'));
    assert.throws(() => upstreamVersion('versionName = "1.4.2"\nversionName = "1.5.0"'));
});

test('legacy prereleases and drafts do not consume a stable number', () => {
    const history = [release('ex-4'), { ...release('1.4.2-ex.1'), draft: true }];
    assert.equal(nextVersion(base, history, true).version, '1.4.2-ex.1');
    history.push(release('ex-5'));
    assert.deepEqual(nextVersion(base, history, false), { version: '1.4.2-ex.2-beta.1', suffix: '2-beta.1' });
    assert.equal(nextVersion(base, history, true).version, '1.4.2-ex.2');
});

test('selects numeric maxima independent of order and resets beta after stable', () => {
    const history = ['1.4.2-ex.10', '1.4.2-ex.11-beta.10', '1.4.2-ex.9', '1.4.2-ex.11-beta.2',
        '1.4.2-ex.9-beta.40', '1.4.20-ex.30', 'other'].map(release);
    assert.equal(nextVersion(base, history, false).version, '1.4.2-ex.11-beta.11');
    assert.equal(nextVersion(base, history, true).version, '1.4.2-ex.11');
    history.push(release('1.4.2-ex.11'));
    assert.equal(nextVersion(base, history, false).version, '1.4.2-ex.12-beta.1');
});

test('new upstream patch and minor releases start fresh', () => {
    for (const upstream of ['1.4.3', '1.5.0']) {
        const history = ['ex-5', '1.4.2-ex.2', '1.4.2-ex.3-beta.1'].map(release);
        assert.equal(nextVersion(upstream, history, false).version, upstream + '-ex.1-beta.1');
        assert.equal(nextVersion(upstream, history, true).version, upstream + '-ex.1');
    }
});

test('upstream prereleases retain their qualifier and count Ex tags separately', () => {
    const preview = upstreamVersion('versionName = "1.4.3-prerelease"');
    assert.equal(preview, '1.4.3-prerelease');
    const history = ['1.4.3-prerelease-ex.1', '1.4.3-prerelease-ex.2-beta.3', '1.4.3-ex.5'].map(release);
    assert.equal(nextVersion(preview, history, false).version, '1.4.3-prerelease-ex.2-beta.4');
    assert.equal(nextVersion('1.4.3', history, false).version, '1.4.3-ex.6-beta.1');
    assert.throws(() => upstreamVersion('versionName = "1.4.3-prerelease-ex.1"'));
});
