// @vitest-environment node
import { readFileSync } from 'node:fs';
import { JSDOM } from 'jsdom';
import { afterEach, expect, test, vi } from 'vitest';

// Until it moves into this app, the server's own charger page. Chargers connect without a login, so
// everything they report about themselves is untrusted.
const html = readFileSync(new URL('../../../src/main/resources/ocpp.html', import.meta.url), 'utf8');
const evil = `<img src=x onerror="hacked()">');hacked();('`;

let page: JSDOM;
afterEach(() => page.window.close());

function open() {
  const requests: { path: string; init?: RequestInit }[] = [];
  const answers: Record<string, unknown> = {
    '/chargepoints': [{ chargePointId: evil, vendor: evil, model: evil, accepted: false }],
    '/idtags': [{ idTag: evil, status: evil }],
    '/transactions': [{ transactionId: 7, chargePointId: evil, idTag: evil, meterStart: 100, meterStop: 600 }],
  };
  const hacked = vi.fn();
  page = new JSDOM(html, {
    runScripts: 'dangerously',
    url: 'http://ems.test/ocpp-ui',
    beforeParse(window) {
      Object.assign(window, {
        hacked,
        WebSocket: class { constructor() { setTimeout(() => (this as unknown as { onopen(): void }).onopen(), 0); } },
        fetch: async (path: string, init?: RequestInit) => {
          requests.push({ path, init });
          return { ok: true, json: async () => answers[path.replace('/ocpp-ui/api', '')] };
        },
      });
    },
  });
  return { document: page.window.document, requests, hacked };
}

test('shows what a charger reports as text, never as HTML', async () => {
  const { document } = open();
  await vi.waitFor(() => expect(document.querySelector('#transactions')!.textContent).toContain('500'));
  for (const id of ['allowList', 'idTags', 'transactions']) {
    const list = document.getElementById(id)!;
    expect(list.querySelector('img'), id).toBeNull();
    expect(list.textContent, id).toContain(evil);
  }
});

test('the buttons act on the exact id and run nothing else', async () => {
  const { document, requests, hacked } = open();
  await vi.waitFor(() => expect(document.querySelector('#allowList button')).not.toBeNull());
  await vi.waitFor(() => expect(document.querySelector('#idTags button')).not.toBeNull());
  (document.querySelector('#allowList button') as HTMLButtonElement).click();
  (document.querySelector('#idTags button') as HTMLButtonElement).click();
  const paths = requests.filter((r) => r.init?.method).map((r) => `${r.init!.method} ${r.path}`);
  expect(paths).toEqual([
    `POST /ocpp-ui/api/chargepoints/${encodeURIComponent(evil)}/accepted`,
    `DELETE /ocpp-ui/api/idtags/${encodeURIComponent(evil)}`,
  ]);
  expect(hacked).not.toHaveBeenCalled();
});
