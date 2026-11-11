// Script for compiling build behavior. It is built in the build plug-in and cannot be modified currently.
export { legacyAppTasks } from '@ohos/hvigor-ohos-plugin';

/*
 * Fix for old DevEco 3.1: the lite .bin signing step writes ONLY the signature over the
 * app file (same path for input and output), so the packaged .bin ends up ~6.6 KB with
 * no app inside. This keeps a copy of the app before signing and, once signing finishes,
 * rebuilds the file as "app + signature" (the layout the watch expects).
 */
declare const require: any;
const fs = require('fs');
const cp = require('child_process');

const TAG = '[binSignFix]';
const log = (s: string) => (globalThis as any).console.log(s);

function argsOf(file: any, args: any): string[] {
  const list: string[] = [];
  if (typeof file === 'string') list.push(file);
  if (Array.isArray(args)) for (const a of args) list.push(String(a));
  if (list.length === 1) {
    // exec('java -jar ... -inFile x -outFile y') : split a plain command string
    return list[0].match(/"[^"]*"|\S+/g)!.map((s: string) => s.replace(/^"|"$/g, ''));
  }
  return list;
}

function valueAfter(list: string[], key: string): string | undefined {
  const i = list.findIndex((a) => a.toLowerCase() === key.toLowerCase());
  return i >= 0 && i + 1 < list.length ? list[i + 1] : undefined;
}

/** Returns a "finish" callback if this command signs a lite .bin, otherwise undefined. */
function prepare(file: any, args: any): (() => void) | undefined {
  let list: string[];
  try {
    list = argsOf(file, args);
  } catch (e) {
    return undefined;
  }
  const inFile = valueAfter(list, '-inFile');
  const outFile = valueAfter(list, '-outFile');
  if (!inFile || !outFile || !/\.bin$/i.test(inFile) || !fs.existsSync(inFile)) return undefined;
  const app: any = fs.readFileSync(inFile);
  if (app.length === 0 || app[0] !== 0xbe) return undefined; // not an unsigned lite bin
  log(`${TAG} signing ${inFile} (${app.length} bytes) -> ${outFile}`);
  let done = false;
  return () => {
    if (done) return;
    done = true;
    try {
      const out: any = fs.readFileSync(outFile);
      if (out.length > 0 && out[0] === 0xbe) {
        log(`${TAG} signed file already contains the app (${out.length} bytes), nothing to do`);
        return;
      }
      fs.writeFileSync(outFile, (globalThis as any).Buffer.concat([app, out]));
      log(`${TAG} rebuilt ${outFile}: app ${app.length} + signature ${out.length} bytes`);
    } catch (e) {
      log(`${TAG} could not rebuild ${outFile}: ${e}`);
    }
  };
}

function wrapAsync(name: string) {
  const orig = cp[name];
  if (typeof orig !== 'function') return;
  cp[name] = function (this: any, ...a: any[]) {
    const finish = prepare(a[0], name === 'exec' ? undefined : a[1]);
    if (!finish) return orig.apply(this, a);
    const cbIndex = a.findIndex((x: any) => typeof x === 'function');
    if (cbIndex >= 0) {
      const cb = a[cbIndex];
      a[cbIndex] = function (this: any, ...r: any[]) {
        finish();
        return cb.apply(this, r);
      };
    }
    const child = orig.apply(this, a);
    if (child && typeof child.prependListener === 'function') {
      child.prependListener('exit', () => finish());
      child.prependListener('close', () => finish());
    }
    return child;
  };
}

function wrapSync(name: string) {
  const orig = cp[name];
  if (typeof orig !== 'function') return;
  cp[name] = function (this: any, ...a: any[]) {
    const finish = prepare(a[0], name === 'execSync' ? undefined : a[1]);
    const result = orig.apply(this, a);
    if (finish) finish();
    return result;
  };
}

if (!cp.__binSignFix) {
  cp.__binSignFix = true;
  ['spawn', 'execFile', 'exec', 'fork'].forEach(wrapAsync);
  ['spawnSync', 'execFileSync', 'execSync'].forEach(wrapSync);
  log(`${TAG} active`);
}
