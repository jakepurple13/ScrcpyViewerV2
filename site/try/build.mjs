// Bundles the browser version (try.html) into the given folder: node build.mjs <outDir> [--test]
// SERVER_VERSION names the scrcpy-server hosted beside it. --test adds the hooks site/test/try.cjs uses; the public
// page is never built with it.
import { build } from 'esbuild';
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const [out, ...flags] = process.argv.slice(2);
const version = process.env.SERVER_VERSION;
if (!out) throw new Error('Usage: node build.mjs <outDir> [--test]');
if (!version) throw new Error('SERVER_VERSION is not set');
const here = name => fileURLToPath(new URL(name, import.meta.url));

await build({
  entryPoints: { try: here('src/main.js'), style: here('try.css') },
  outdir: out,
  bundle: true,
  format: 'esm',
  splitting: true,
  minify: true,
  target: 'es2022',
  define: { SERVER_VERSION: JSON.stringify(version), TEST_BUILD: String(flags.includes('--test')) },
  logLevel: 'warning',
});

// Both licenses ask for their text to travel with the code.
const tango = readdirSync(here('node_modules/@yume-chan')).map(name => `@yume-chan/${name}`);
const text = name => readFileSync(here(name), 'utf8').trim();
writeFileSync(`${out}/licenses.txt`, [
  `${tango.join(', ')}\n\n${text('node_modules/@yume-chan/adb/LICENSE')}`,
  `scrcpy (scrcpy-server ${version})\n\n${text('scrcpy-LICENSE.txt')}`,
].join(`\n\n${'='.repeat(78)}\n\n`) + '\n');
