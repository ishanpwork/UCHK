const API_ORIGIN = 'http://localhost:4000';
const WEB_ORIGIN = 'http://localhost:3000';

const statusEl = document.getElementById('status');
const emailEl = document.getElementById('email');
const clipEl = document.getElementById('clip');

async function refreshStatus() {
  const { uchSessionToken, uchEmail } = await chrome.storage.local.get(['uchSessionToken', 'uchEmail']);
  statusEl.textContent = uchSessionToken ? `Connected as ${uchEmail}` : 'Not signed in';
}

document.getElementById('signinBtn').addEventListener('click', async () => {
  const email = emailEl.value.trim();
  if (!email) return;
  const res = await fetch(`${API_ORIGIN}/v1/auth/session`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, device_name: 'Chrome Extension', platform: 'extension' }),
  });
  const data = await res.json();
  if (res.ok) {
    await chrome.storage.local.set({ uchSessionToken: data.session_token, uchEmail: data.account.email });
    await refreshStatus();
  } else {
    statusEl.textContent = data.message || 'Sign-in failed';
  }
});

document.getElementById('saveClipBtn').addEventListener('click', async () => {
  const { uchSessionToken } = await chrome.storage.local.get(['uchSessionToken']);
  if (!uchSessionToken || !clipEl.value.trim()) return;
  const res = await fetch(`${API_ORIGIN}/v1/content/text`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${uchSessionToken}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ title: 'Extension Clip', text: clipEl.value }),
  });
  statusEl.textContent = res.ok ? 'Saved clip!' : 'Failed (check sensitive data or auth)';
  if (res.ok) clipEl.value = '';
});

document.getElementById('saveTabBtn').addEventListener('click', async () => {
  const { uchSessionToken } = await chrome.storage.local.get(['uchSessionToken']);
  if (!uchSessionToken) return;
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  if (!tab?.url) return;
  const res = await fetch(`${API_ORIGIN}/v1/content/url-import`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${uchSessionToken}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ url: tab.url, title: tab.title }),
  });
  statusEl.textContent = res.ok ? 'Saved tab URL!' : 'URL blocked or failed';
});

document.getElementById('openAppBtn').addEventListener('click', () => {
  chrome.tabs.create({ url: WEB_ORIGIN });
});

void refreshStatus();
