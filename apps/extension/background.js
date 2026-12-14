const API_ORIGIN = 'http://localhost:4000';

chrome.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.create({
    id: 'uch-save-selection',
    title: 'Save selected text to UCH',
    contexts: ['selection'],
  });
  chrome.contextMenus.create({
    id: 'uch-save-link',
    title: 'Save link to UCH',
    contexts: ['link'],
  });
});

chrome.contextMenus.onClicked.addListener(async (info) => {
  const { uchSessionToken } = await chrome.storage.local.get(['uchSessionToken']);
  if (!uchSessionToken) return;

  if (info.menuItemId === 'uch-save-selection' && info.selectionText) {
    await fetch(`${API_ORIGIN}/v1/content/text`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${uchSessionToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        title: `Selection: ${info.selectionText.slice(0, 40)}`,
        text: info.selectionText,
        logical_type: 'text',
      }),
    });
  } else if (info.menuItemId === 'uch-save-link' && info.linkUrl) {
    await fetch(`${API_ORIGIN}/v1/content/url-import`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${uchSessionToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ url: info.linkUrl }),
    });
  }
});
