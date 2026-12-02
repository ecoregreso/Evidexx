const repository = 'ecoregreso/Evidexx';
const repositoryUrl = `https://github.com/${repository}`;
const releaseApi = `https://api.github.com/repos/${repository}/releases/latest`;
const filename = 'eviddex-android.apk';
const sourceLinks = {
  repositoryUrl,
  actionsUrl: `${repositoryUrl}/actions/workflows/android-verification.yml`,
};
const headers = { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' };

interface ReleaseAsset {
  name: string;
  state: string;
  size: number;
  digest?: string;
  browser_download_url: string;
}

/** APK bytes stay on the project's public release host. */
export async function androidApkResponse(request: Request, url: URL, upstreamFetch: typeof fetch): Promise<Response> {
  const unavailable = (error: string, status = 503) =>
    Response.json({ available: false, source: 'unavailable', error, ...sourceLinks }, { status, headers });
  const noRelease = 'A public Android APK is not available yet.';

  try {
    const upstream = await upstreamFetch(releaseApi, {
      headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'Evidexx' },
      redirect: 'manual',
      signal: AbortSignal.any([request.signal, AbortSignal.timeout(8000)]),
    });
    if (!upstream.ok) {
      void upstream.body?.cancel().catch(() => {});
      return unavailable(upstream.status === 404 ? noRelease : 'Android release information is temporarily unavailable.');
    }
    const release: { tag_name?: string; draft?: boolean; prerelease?: boolean; published_at?: string; assets?: ReleaseAsset[] } = await upstream.json();
    if (typeof release.tag_name !== 'string' || !release.tag_name || release.draft || release.prerelease || !Array.isArray(release.assets)) {
      return unavailable(noRelease);
    }
    const asset = release.assets.find(item => item?.name === filename && item.state === 'uploaded');
    const sha256 = typeof asset?.digest === 'string' ? /^sha256:([a-f0-9]{64})$/i.exec(asset.digest)?.[1].toLowerCase() : undefined;
    const releaseUrl = `${repositoryUrl}/releases/download/${encodeURIComponent(release.tag_name)}/${filename}`;
    if (!asset || !sha256 || !Number.isSafeInteger(asset.size) || asset.size < 1 || asset.browser_download_url !== releaseUrl) {
      return unavailable(noRelease);
    }

    if (url.pathname === '/api/download/apk/metadata') {
      return Response.json({
        available: true, source: 'github-release', filename, sha256, size: asset.size,
        releaseTag: release.tag_name, publishedAt: release.published_at,
        downloadUrl: `/api/download/apk?sha256=${sha256}`, ...sourceLinks,
      }, { headers });
    }
    const expected = url.searchParams.get('sha256');
    if (expected !== null && expected !== sha256) return unavailable('A new APK is available. Refresh the download panel to verify it.', 409);
    return new Response(null, { status: 302, headers: { ...headers, Location: releaseUrl } });
  } catch {
    return unavailable('Android release information is temporarily unavailable.');
  }
}
