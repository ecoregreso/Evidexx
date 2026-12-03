export function SecureBrowserRequired() {
  const localUrl = new URL(window.location.href);
  localUrl.protocol = 'http:';
  localUrl.hostname = 'localhost';

  return <main style={{ minHeight: '100vh', display: 'grid', placeItems: 'center', padding: '1.5rem', background: '#0a0a0a', color: '#f5f5f5' }}>
    <section style={{ maxWidth: '33rem', display: 'grid', gap: '1rem' }} aria-labelledby="secure-browser-title">
      <h1 id="secure-browser-title" style={{ fontSize: '1.5rem', fontWeight: 700 }}>Eviddex needs a secure browser connection</h1>
      <p>Eviddex uses browser cryptography to protect and verify your evidence. Open an HTTPS Eviddex address on your phone or another device.</p>
      {window.location.protocol === 'http:' && window.location.hostname !== 'localhost' &&
        <p>On the computer running Eviddex, <a href={localUrl.href} style={{ color: '#6ee7b7', textDecoration: 'underline' }}>open Eviddex on localhost</a>.</p>}
    </section>
  </main>;
}
