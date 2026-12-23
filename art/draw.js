// Turns art/scenes/*.svg into the pictures Harbour ships with. Run from the repository: node art/draw.js
// Needs Playwright with Chromium, and Python with Pillow. data-when on each drawing says when it is for: day, night or any.
const { chromium } = require('playwright');
const { execFileSync } = require('child_process');
const fs = require('fs'), os = require('os'), path = require('path');
const from = path.join(__dirname, 'scenes'), to = path.join(__dirname, '../app/src/main/assets/scenes');
(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'scenes-'));
  const browser = await chromium.launch();
  const list = await Promise.all(fs.readdirSync(from).filter(f => f.endsWith('.svg')).sort().map(async file => {
    const svg = fs.readFileSync(path.join(from, file), 'utf8'), name = path.basename(file, '.svg');
    const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
    await page.setContent(`<style>*{margin:0}svg{display:block}</style>${svg}`);
    await page.screenshot({ path: path.join(tmp, `${name}.png`) });
    return `${name} ${/data-when="(\w+)"/.exec(svg)[1]}`;
  }));
  await browser.close();
  fs.mkdirSync(to, { recursive: true });
  process.stdout.write(execFileSync('python3', [path.join(__dirname, 'pack.py'), tmp, to, ...list]));
  fs.rmSync(tmp, { recursive: true });
})();
