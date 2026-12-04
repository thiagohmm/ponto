import { chromium } from 'playwright';
const b = await chromium.launch();
const p = await b.newPage({ viewport: { width: 1280, height: 900 } });
await p.goto('http://127.0.0.1:8099/chamados');
await p.waitForSelector('.ticket-row', { timeout: 15000 });
await p.screenshot({ path: '/tmp/chamados-1.png', fullPage: true });
// marca dois chamados e arma a barra de exportação
await p.locator('.ticket-select').first().check();
await p.locator('.ticket-select').nth(1).check();
await p.screenshot({ path: '/tmp/chamados-2.png', fullPage: true });
// arquivar o segundo
p.once('dialog', d => d.accept());
const confirmBtn = p.getByRole('button', { name: 'Arquivar', exact: true });
await confirmBtn.first().click();
await p.waitForTimeout(600);
const chip = p.getByRole('tab', { name: /Arquivado/ });
await chip.click();
await p.waitForTimeout(800);
await p.screenshot({ path: '/tmp/chamados-3.png', fullPage: true });
console.log('chips:', await p.locator('.ticket-chip').allTextContents());
console.log('acoes arquivado:', await p.locator('.ticket-actions button, .ticket-actions a').allTextContents());
await b.close();
