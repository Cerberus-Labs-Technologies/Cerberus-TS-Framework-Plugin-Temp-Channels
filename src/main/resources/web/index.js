export async function mount(root, api) {
  const abort = new AbortController();
  let busy = false, settingsLoaded = false, timer;
  root.innerHTML = `
    <section class="temp-page" aria-label="Temp Channels verwalten">
      <div class="temp-intro"><p>Ein Erstellungs-Channel. Ein eigener Raum pro Nutzer.</p><button type="button" data-reload>Datei neu laden</button></div>
      <p role="alert" data-error hidden></p><p role="status" aria-live="polite" data-message></p>
      <div class="temp-metrics"><article><h3>Status</h3><p data-state>Wird geladen …</p></article>
        <article><h3>Erstellungs-Channel</h3><p data-launcher>—</p></article><article><h3>Verwaltete Channels</h3><p data-count>—</p></article></div>
      <section class="temp-panel"><h3>Aktuelle Channels</h3><p data-empty>Zurzeit gibt es keine verwalteten Temp-Channels.</p><div data-channels class="temp-channels"></div></section>
      <section class="temp-panel"><h3>Einstellungen</h3><p>Namen, Standardlimit und Löschfrist gelten für neu erstellte Channels. Bestehende Räume bleiben erhalten.</p>
        <form data-settings><div class="temp-fields">
          <label class="temp-check"><input type="checkbox" name="enabled"> Neue Channels und Plugin-Bereinigung aktiv</label>
          <label>Erstellungs-Channel-ID<input type="number" name="launcher-channel-id" min="0" required><small>0 = anhand des Namens suchen</small></label>
          <label>Erstellungs-Channel-Name<input name="launcher-channel-name" maxlength="40" required></label>
          <label class="temp-check"><input type="checkbox" name="create-launcher"> Erstellungs-Channel bei Bedarf anlegen</label>
          <label>Ziel-Parent-ID<input type="number" name="parent-channel-id" min="0" required><small>0 = Hauptebene</small></label>
          <label>Namensvorlage<input name="channel-name-template" maxlength="100" required><small>{name} = Nickname, {id} = Client-ID</small></label>
          <label>Standardlimit<input type="number" name="default-max-clients" min="0" max="100" required><small>0 = unbegrenzt</small></label>
          <label>Löschfrist in Sekunden<input type="number" name="delete-delay-seconds" min="5" max="3600" required></label>
          <label>Maximale Channel-Anzahl<input type="number" name="max-channels" min="1" max="100" required></label>
          <label>Erstellungs-Cooldown in Sekunden<input type="number" name="creation-cooldown-seconds" min="5" max="300" required></label>
          <label>Channelgruppe für Ersteller<input type="number" name="owner-channel-group-id" min="0" required><small>0 = Besitzer verwaltet über !temp</small></label>
          <label>Ausgenommene Servergruppen<input name="ignore-server-group-ids" placeholder="6, 9"><small>IDs mit Komma trennen</small></label>
          <label>Ausgenommene UIDs<textarea name="ignore-unique-ids" rows="3"></textarea><small>Eine UID pro Zeile; Framework-Medienbots sind automatisch ausgenommen.</small></label>
        </div><button type="submit">Speichern & anwenden</button></form>
      </section><footer>Ersteller können mit <code>!temp name Mein Raum</code> und <code>!temp limit 5</code> ihren Raum ändern.
      Der TS-Server räumt leere temporäre Räume auch bei pausiertem Plugin auf.</footer>
    </section>`;
  const find = selector => root.querySelector(selector);
  const form = find('form');
  const showError = text => { find('[data-error]').textContent = text || ''; find('[data-error]').hidden = !text; };
  function render(data, fill = false) {
    find('[data-state]').textContent = !data.connected ? 'TeamSpeak getrennt' : data.enabled ? 'Aktiv' : 'Pausiert';
    find('[data-launcher]').textContent = data.launcherId ? `Channel ${data.launcherId}` : 'Noch nicht aufgelöst';
    find('[data-count]').textContent = String(data.channels.length);
    find('[data-empty]').hidden = data.channels.length > 0;
    find('[data-channels]').replaceChildren(...data.channels.map(channel => {
      const card = document.createElement('article'), title = document.createElement('h4'), detail = document.createElement('p');
      title.textContent = channel.name; detail.textContent = `Channel ${channel.id} · ${channel.owner} · ${channel.clients} verbunden`;
      card.append(title, detail); return card;
    }));
    if (!settingsLoaded || fill) {
      for (const [key, value] of Object.entries(data.settings)) {
        const input = form.elements.namedItem(key);
        if (typeof value === 'boolean') input.checked = value;
        else if (Array.isArray(value)) input.value = value.join(key === 'ignore-unique-ids' ? '\n' : ', ');
        else input.value = value;
      }
      settingsLoaded = true;
    }
    showError(data.error);
  }
  async function request(path, options = {}, fill = false) {
    if (busy || abort.signal.aborted) return;
    busy = true;
    for (const button of root.querySelectorAll('button')) button.disabled = true;
    try {
      const data = await api.request(path, { ...options, signal: abort.signal }); render(data, fill);
      if (options.method) find('[data-message]').textContent = 'Einstellungen übernommen. Änderungen werden bei der nächsten Prüfung angewendet.';
    } catch (error) { if (!abort.signal.aborted) showError(error.message || 'Anfrage fehlgeschlagen.'); }
    finally { busy = false; if (!abort.signal.aborted) for (const button of root.querySelectorAll('button')) button.disabled = false; }
  }
  form.addEventListener('submit', event => {
    event.preventDefault(); if (!form.reportValidity()) return;
    const values = {};
    for (const input of form.elements) {
      if (!input.name) continue;
      if (input.type === 'checkbox') values[input.name] = input.checked;
      else if (input.type === 'number') values[input.name] = Number(input.value);
      else if (input.name === 'ignore-server-group-ids') {
        const parts = input.value.split(',').map(value => value.trim()).filter(Boolean);
        if (parts.some(value => !/^\d+$/.test(value))) { showError('Servergruppen als positive IDs mit Komma trennen.'); return; }
        values[input.name] = parts.map(Number);
      } else if (input.name === 'ignore-unique-ids') values[input.name] = input.value.split('\n').map(value => value.trim()).filter(Boolean);
      else values[input.name] = input.value;
    }
    request('/settings', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(values) }, true);
  }, { signal: abort.signal });
  find('[data-reload]').addEventListener('click', () => request('/reload', { method: 'POST' }, true), { signal: abort.signal });
  await request('/status'); timer = setInterval(() => request('/status'), 5000);
  return () => { clearInterval(timer); abort.abort(); root.replaceChildren(); };
}
