import { legacyHapTasks } from '@ohos/hvigor-ohos-plugin';
import { hvigor } from '@ohos/hvigor';
import * as fs from 'fs';
import * as path from 'path';

/*
 * GT 3 Pro fix (install error 40):
 * The new DevEco writes apiVersion as 40000010 ("4.0.0(10)") into the package config.json.
 * The watch's installer reads any value >= 1000 as a new-style API version and compares it
 * with a firmware setting the GT 3 Pro doesn't have, so it rejects the package as
 * "invalid configuration". This plugin sets the value to 6/6 (the old style, which the
 * watch accepts) before the package is built.
 */
const LITE_API = 6;

function fixConfig(file: string): void {
  let obj: any;
  try {
    obj = JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch (e) {
    return;
  }
  const api = obj && obj.app && obj.app.apiVersion;
  if (!api || typeof api.compatible !== 'number' || api.compatible < 1000) {
    return;
  }
  api.compatible = LITE_API;
  api.target = LITE_API;
  fs.writeFileSync(file, JSON.stringify(obj, null, 2));
  console.log(`[liteApiFix] apiVersion -> ${LITE_API}/${LITE_API}: ${file}`);
}

function walk(dir: string): void {
  let entries: fs.Dirent[];
  try {
    entries = fs.readdirSync(dir, { withFileTypes: true });
  } catch (e) {
    return;
  }
  for (const e of entries) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) {
      walk(p);
    } else if (e.name === 'config.json') {
      fixConfig(p);
    }
  }
}

function liteApiFix() {
  return {
    pluginId: 'liteApiFix',
    apply(node: any) {
      const root = typeof node.getNodePath === 'function' ? node.getNodePath() : __dirname;
      const buildDir = path.join(root, 'build');
      const fixAll = () => walk(buildDir);

      hvigor.nodesEvaluated(() => {
        const tasks: any[] = typeof node.getAllTasks === 'function' ? node.getAllTasks() : [];
        let hooked = 0;
        for (const t of tasks) {
          if (t && typeof t.beforeRun === 'function' && typeof t.afterRun === 'function') {
            t.beforeRun(fixAll);
            t.afterRun(fixAll);
            hooked++;
          }
        }
        console.log(`[liteApiFix] hooked ${hooked} tasks: ` +
          tasks.map((t: any) => (t && typeof t.getName === 'function') ? t.getName() : '?').join(', '));
        if (hooked === 0) {
          console.log('[liteApiFix] WARNING: no tasks hooked. node methods: ' +
            Object.getOwnPropertyNames(Object.getPrototypeOf(node)).join(', '));
        }
      });
    }
  };
}

export default {
    system: legacyHapTasks,  /* Built-in plugin of Hvigor. It cannot be modified. */
    plugins: [liteApiFix()]  /* Sets apiVersion to 6/6 for the GT 3 Pro (see above). */
}
