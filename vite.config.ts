import { defineConfig, type Plugin } from 'vite';
import { readFileSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { createHash } from 'node:crypto';
const web = resolve(import.meta.dirname, 'big-market-web');
const classics = readdirSync(web).filter(name => name.endsWith('.js'));
const styles = readdirSync(web).filter(name => name.endsWith('.css'));
const version = createHash('sha256');
for (const name of readdirSync(web).filter(name => /\.(html|js|css)$/.test(name)).sort()) version.update(readFileSync(resolve(web, name)));
const stamp = encodeURIComponent(process.env.APP_VERSION || version.digest('hex').slice(0, 12));
const legacyOutput: Plugin = {
  name: 'static-classic-script-compatibility',
  transformIndexHtml: { order: 'pre', handler: html => html.replaceAll('__APP_VERSION__', stamp)
    // Shared CSS extraction can put the legacy base after page overrides. Keep
    // the static pages' declared stylesheet order while bundling their TS modules.
    .replace(/<link\b[^>]*\brel="stylesheet"[^>]*>/g, link => {
      if (!styles.some(name => link.includes('href="./' + name))) return link;
      const ordered = link.replace(/href="(\.\/[^"?]+\.css)"/, 'href="$1?v=' + stamp + '"');
      return '<!--static-stylesheet:' + Buffer.from(ordered).toString('base64') + '-->';
    }) },
  generateBundle() {
    for (const name of classics) {
      let source = readFileSync(resolve(web, name), 'utf8');
      if (name === 'config.js') source = source.replace('return "http://127.0.0.1:8080/api/v1";', 'return "/api/v1";');
      this.emitFile({ type: 'asset', fileName: name, source });
    }
    for (const name of styles) this.emitFile({ type: 'asset', fileName: name, source: readFileSync(resolve(web, name), 'utf8') });
  },
};
const restoreStyles: Plugin = {
  name: 'restore-static-stylesheets',
  transformIndexHtml: { order: 'post', handler: html => html.replace(/<!--static-stylesheet:([A-Za-z0-9+/=]+)-->/g,
    (_, encoded: string) => Buffer.from(encoded, 'base64').toString('utf8')) },
};
export default defineConfig({
  root: web, base: './', plugins: [legacyOutput, restoreStyles],
  server: { host: '127.0.0.1', port: 5173, strictPort: true, proxy: { '^/api/': 'http://127.0.0.1:8080' } },
  build: { outDir: resolve(import.meta.dirname, 'dist/big-market-web'), emptyOutDir: true,
    rolldownOptions: { input: Object.fromEntries(readdirSync(web).filter(name => name.endsWith('.html')).map(name => [name.replace('.html', ''), resolve(web, name)])) } },
});
