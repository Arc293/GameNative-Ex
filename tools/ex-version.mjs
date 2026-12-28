import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

export function upstreamVersion(gradle) {
    const names = [...gradle.matchAll(/^\s*versionName\s*=\s*"([^"]+)"/gm)];
    if (names.length !== 1 || !/^\d+\.\d+\.\d+(?:-prerelease)?$/.test(names[0][1])) {
        throw new Error('Expected exactly one GameNative x.y.z or x.y.z-prerelease versionName');
    }
    return names[0][1];
}

export function nextVersion(base, releases, stable) {
    let revision = 1;
    const betas = new Map();
    for (const { tag_name, draft } of releases) {
        if (draft) continue;
        // Keep the original download URL for the first device-tested release.
        const tag = tag_name === 'ex-5' ? '1.4.2-ex.1' : tag_name;
        const match = /^(\d+\.\d+\.\d+(?:-prerelease)?)-ex\.([1-9]\d*)(?:-beta\.([1-9]\d*))?$/.exec(tag);
        if (!match || match[1] !== base) continue;
        const n = Number(match[2]);
        if (match[3]) {
            betas.set(n, Math.max(betas.get(n) ?? 0, Number(match[3])));
        } else {
            revision = Math.max(revision, n + 1);
        }
    }
    const suffix = stable ? String(revision) : revision + '-beta.' + ((betas.get(revision) ?? 0) + 1);
    return { suffix, version: base + '-ex.' + suffix };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
    const base = upstreamVersion(readFileSync('app/build.gradle.kts', 'utf8'));
    const releases = JSON.parse(readFileSync(0, 'utf8')).flat();
    const { version, suffix } = nextVersion(base, releases, process.env.STABLE === 'true');
    console.log('version=' + version);
    console.log('suffix=' + suffix);
}
