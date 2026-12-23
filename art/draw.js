// Turns art/scenes/*.svg into the pictures Harbour ships with. Run from the repository: node art/draw.js
// Needs Playwright with Chromium, and Python with Pillow. Each drawing has three groups: what is behind the
// character ("back"), the character ("friend") and what it stands behind ("front").
const { chromium } = require('playwright');
const { execFileSync } = require('child_process');
const fs = require('fs'), os = require('os'), path = require('path');
const from = path.join(__dirname, 'scenes'), to = path.join(__dirname, '../app/src/main/assets/scenes');
(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'scenes-'));
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
  const list = [];
  for (const file of fs.readdirSync(from).filter(f => f.endsWith('.svg')).sort()) {
    const svg = fs.readFileSync(path.join(from, file), 'utf8'), name = path.basename(file, '.svg');
    await page.setContent(`<style>*{margin:0}body{background:transparent}svg{display:block}</style>${svg}`);
    for (const [shot, on] of [['back', ['back', 'front']], ['friend', ['friend']], ['front', ['front']]]) {
      await page.evaluate(on => ['back', 'friend', 'front'].forEach(g => { document.getElementById(g).style.display = on.includes(g) ? '' : 'none'; }), on);
      await page.screenshot({ path: path.join(tmp, `${name}-${shot}.png`), omitBackground: true });
    }
    list.push(`${name} ${/data-when="(\w+)"/.exec(svg)[1]}`);
  }
  await browser.close();
  fs.mkdirSync(to, { recursive: true });
  process.stdout.write(execFileSync('python3', [path.join(__dirname, 'pack.py'), tmp, to, ...list]));
  fs.rmSync(tmp, { recursive: true });
})();
