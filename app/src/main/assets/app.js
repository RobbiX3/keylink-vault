(function () {
  "use strict";

  const STORAGE_KEY = "keylink.vault.v1";
  const THEME_KEY = "keylink.theme";
  const CATEGORIES = ["Tutte", "Preferiti", "Università", "Studio", "Lavoro", "Social", "Banca", "Altro"];

  const $ = (s) => document.querySelector(s);
  const native = window.KeyLinkNative || null;

  const state = {
    items: [],
    tab: "all",
    cat: "Tutte",
    q: "",
    revealed: new Set(),
    editingId: null,
    formType: "password",
    pendingImportRaw: null,
    pendingImportEnc: false,
    parsedNotes: [],
  };

  function uid() {
    return Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
  }

  function esc(s) {
    return String(s || "").replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
  }

  function toast(msg) {
    const el = $("#toast");
    el.textContent = msg;
    el.hidden = false;
    clearTimeout(toast._t);
    toast._t = setTimeout(() => { el.hidden = true; }, 2200);
  }

  function loadVaultData() {
    let raw = "";
    try {
      raw = native ? native.loadVault() : (localStorage.getItem(STORAGE_KEY) || "");
    } catch (e) { raw = ""; }
    if (!raw) {
      state.items = [];
      return;
    }
    try {
      const parsed = JSON.parse(raw);
      state.items = Array.isArray(parsed.items) ? parsed.items : (Array.isArray(parsed) ? parsed : []);
    } catch (e) {
      state.items = [];
    }
  }

  function persistVaultData() {
    const payload = JSON.stringify({
      format: "keylink-vault",
      version: 1,
      updatedAt: Date.now(),
      items: state.items,
    }, null, 2);
    try {
      if (native) native.saveVault(payload);
      else localStorage.setItem(STORAGE_KEY, payload);
    } catch (e) {
      toast("Errore salvataggio locale");
    }
    return payload;
  }

  function applyTheme(dark) {
    document.documentElement.dataset.theme = dark ? "dark" : "light";
    try { localStorage.setItem(THEME_KEY, dark ? "dark" : "light"); } catch (e) {}
    if (native && native.setTheme) native.setTheme(!!dark);
  }

  function filteredItems() {
    const q = state.q.trim().toLowerCase();
    return state.items
      .filter((it) => {
        if (state.tab === "password" && it.type !== "password") return false;
        if (state.tab === "link" && it.type !== "link") return false;
        if (state.cat === "Preferiti" && !it.fav) return false;
        if (state.cat !== "Tutte" && state.cat !== "Preferiti" && it.category !== state.cat) return false;
        if (!q) return true;
        return [it.title, it.email, it.username, it.url, it.category, it.notes]
          .some((v) => String(v || "").toLowerCase().includes(q));
      })
      .sort((a, b) => (!!b.fav - !!a.fav) || ((b.updatedAt || 0) - (a.updatedAt || 0)));
  }

  function renderCategories() {
    const box = $("#catChips");
    box.textContent = "";
    CATEGORIES.forEach((c) => {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "chip" + (state.cat === c ? " on" : "");
      btn.textContent = c === "Preferiti" ? "★ Preferiti" : c;
      btn.onclick = () => { state.cat = c; render(); };
      box.append(btn);
    });
  }

  function copyValue(label, value, sensitive) {
    if (!value) return;
    if (native && native.copyText) {
      native.copyText(label, value, !!sensitive);
    } else if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(value).then(() => toast(sensitive ? "Password copiata" : "Copiato")).catch(() => toast("Copiato"));
    } else {
      toast(sensitive ? "Password copiata" : "Copiato");
    }
  }

  function openExternal(url) {
    if (!url) return;
    if (native && native.openUrl) native.openUrl(url);
    else {
      const u = /^https?:\/\//i.test(url) ? url : "https://" + url;
      window.open(u, "_blank", "noopener,noreferrer");
    }
  }

  function shareLink(it) {
    const text = (it.title ? it.title + "\n" : "") + (it.url || "");
    if (native && native.shareText) native.shareText(it.title || "Link KeyLink", text);
    else if (navigator.share) navigator.share({ title: it.title, text: it.url, url: it.url }).catch(() => {});
    else copyValue("Link", it.url, false);
  }

  function render() {
    const pCount = state.items.filter((x) => x.type === "password").length;
    const lCount = state.items.filter((x) => x.type === "link").length;
    $("#countLabel").textContent = `${pCount} password · ${lCount} link`;

    document.querySelectorAll(".tab").forEach((b) => b.classList.toggle("on", b.dataset.tab === state.tab));

    const isBackup = state.tab === "backup";
    $("#controlsWrap").hidden = isBackup;
    $("#mainList").hidden = isBackup;
    $("#backupView").hidden = !isBackup;
    $("#fabAdd").hidden = isBackup;

    if (isBackup) {
      $("#backupStats").innerHTML = `<span class="stat-pill">${pCount} password</span><span class="stat-pill">${lCount} link utili</span>`;
      if (native && native.getVersionName && $("#appVerLabel")) {
        $("#appVerLabel").textContent = `Versione installata: v${native.getVersionName()} · Aggiornamenti automatici da GitHub`;
      }
      return;
    }

    renderCategories();
    const list = $("#mainList");
    list.textContent = "";
    const items = filteredItems();

    if (!items.length) {
      const empty = document.createElement("div");
      empty.className = "empty-state";
      if (state.items.length) {
        empty.innerHTML = "<h3>Nessun risultato</h3><p>Prova a cambiare filtro o testo di ricerca.</p>";
      } else {
        empty.innerHTML = "<h3>Archivio vuoto</h3><p>Tocca <b>+ Aggiungi</b> in basso per salvare una password o un link, oppure importa tutte le tue note in una volta.</p>";
        const impBtn = document.createElement("button");
        impBtn.type = "button";
        impBtn.className = "btn primary";
        impBtn.style.marginTop = "10px";
        impBtn.textContent = "Incolla password e link da Note";
        impBtn.onclick = openNotesImporter;
        empty.append(impBtn);
      }
      list.append(empty);
      return;
    }

    items.forEach((it) => {
      const card = document.createElement("article");
      card.className = "card";

      const head = document.createElement("div");
      head.className = "item-head";
      head.innerHTML = `<div class="item-title-wrap">
        <h3 class="item-title">${esc(it.title)}</h3>
        <div class="badges">
          <span class="badge ${it.type === "password" ? "pw" : "lk"}">${it.type === "password" ? "Password" : "Link utile"}</span>
          <span class="badge">${esc(it.category || "Altro")}</span>
        </div>
      </div>`;

      const star = document.createElement("button");
      star.type = "button";
      star.className = "star-btn" + (it.fav ? " on" : "");
      star.textContent = it.fav ? "★" : "☆";
      star.setAttribute("aria-label", "Preferito");
      star.onclick = () => { it.fav = !it.fav; it.updatedAt = Date.now(); persistVaultData(); render(); };

      const edit = document.createElement("button");
      edit.type = "button";
      edit.className = "edit-btn";
      edit.textContent = "Modifica";
      edit.style.fontSize = "12.5px";
      edit.onclick = () => openModal(it.type, it);

      head.append(star, edit);
      card.append(head);

      const rows = document.createElement("div");
      rows.className = "item-rows";

      if (it.type === "password" && it.email) {
        const r = document.createElement("div");
        r.className = "kv-row";
        r.innerHTML = `<div class="kv-text"><span class="kv-label">Email</span><span class="kv-val">${esc(it.email)}</span></div>`;
        const acts = document.createElement("div");
        acts.className = "kv-actions";
        const cBtn = document.createElement("button");
        cBtn.type = "button"; cBtn.className = "mini-btn"; cBtn.textContent = "Copia";
        cBtn.onclick = () => copyValue("Email", it.email, false);
        acts.append(cBtn);
        r.append(acts);
        rows.append(r);
      }

      if (it.type === "password" && it.username) {
        const r = document.createElement("div");
        r.className = "kv-row";
        r.innerHTML = `<div class="kv-text"><span class="kv-label">Username</span><span class="kv-val">${esc(it.username)}</span></div>`;
        const acts = document.createElement("div");
        acts.className = "kv-actions";
        const cBtn = document.createElement("button");
        cBtn.type = "button"; cBtn.className = "mini-btn"; cBtn.textContent = "Copia";
        cBtn.onclick = () => copyValue("Username", it.username, false);
        acts.append(cBtn);
        r.append(acts);
        rows.append(r);
      }

      if (it.type === "password" && it.password) {
        const shown = state.revealed.has(it.id);
        const r = document.createElement("div");
        r.className = "kv-row";
        r.innerHTML = `<div class="kv-text"><span class="kv-label">Password</span><span class="kv-val mono">${shown ? esc(it.password) : "••••••••••••"}</span></div>`;
        const acts = document.createElement("div");
        acts.className = "kv-actions";
        const vBtn = document.createElement("button");
        vBtn.type = "button"; vBtn.className = "mini-btn"; vBtn.textContent = shown ? "Nascondi" : "Vedi";
        vBtn.onclick = () => {
          if (state.revealed.has(it.id)) state.revealed.delete(it.id);
          else state.revealed.add(it.id);
          render();
        };
        const cBtn = document.createElement("button");
        cBtn.type = "button"; cBtn.className = "mini-btn accent"; cBtn.textContent = "Copia";
        cBtn.onclick = () => copyValue("Password", it.password, true);
        acts.append(vBtn, cBtn);
        r.append(acts);
        rows.append(r);
      }

      if (it.url) {
        const r = document.createElement("div");
        r.className = "kv-row";
        r.innerHTML = `<div class="kv-text"><span class="kv-label">Link</span><span class="kv-val">${esc(it.url)}</span></div>`;
        const acts = document.createElement("div");
        acts.className = "kv-actions";
        const oBtn = document.createElement("button");
        oBtn.type = "button"; oBtn.className = "mini-btn accent"; oBtn.textContent = "Apri";
        oBtn.onclick = () => openExternal(it.url);
        const cBtn = document.createElement("button");
        cBtn.type = "button"; cBtn.className = "mini-btn"; cBtn.textContent = "Copia";
        cBtn.onclick = () => copyValue("Link", it.url, false);
        const sBtn = document.createElement("button");
        sBtn.type = "button"; sBtn.className = "mini-btn"; sBtn.textContent = "Invia";
        sBtn.onclick = () => shareLink(it);
        acts.append(oBtn, cBtn, sBtn);
        r.append(acts);
        rows.append(r);
      }

      if (rows.children.length) card.append(rows);
      if (it.notes) {
        const n = document.createElement("p");
        n.className = "item-notes";
        n.textContent = it.notes;
        card.append(n);
      }

      list.append(card);
    });
  }

  function setFormType(t) {
    state.formType = t;
    document.querySelectorAll("#typeSwitch .seg-btn").forEach((b) => b.classList.toggle("on", b.dataset.type === t));
    $("#pwFields").hidden = t !== "password";
    $("#urlLabel").textContent = t === "password" ? "Sito / Link (opzionale)" : "URL / Link *";
    $("#fUrl").required = t === "link";
  }

  function openModal(type, item) {
    state.editingId = item ? item.id : null;
    $("#modalTitle").textContent = item ? "Modifica voce" : "Nuova voce";
    setFormType(item ? item.type : (type === "link" ? "link" : "password"));
    $("#fTitle").value = item ? item.title : "";
    $("#fEmail").value = item ? (item.email || "") : "";
    $("#fUser").value = item ? (item.username || "") : "";
    $("#fPass").value = item ? (item.password || "") : "";
    $("#fUrl").value = item ? (item.url || "") : "";
    $("#fCat").value = item ? (item.category || "Altro") : (state.cat !== "Tutte" && state.cat !== "Preferiti" ? state.cat : "Università");
    $("#fFav").checked = !!(item && item.fav);
    $("#fNotes").value = item ? (item.notes || "") : "";
    $("#btnDeleteEntry").hidden = !item;
    $("#genOpts").hidden = true;
    $("#editModal").hidden = false;
    setTimeout(() => $("#fTitle").focus(), 40);
  }

  function closeEditModal() {
    $("#editModal").hidden = true;
    state.editingId = null;
  }

  function generatePassword() {
    const len = Number($("#genLen").value || 16);
    const useNum = $("#genNum").checked;
    const useSym = $("#genSym").checked;
    let chars = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ";
    if (useNum) chars += "23456789";
    if (useSym) chars += "!@#$%&*?-_+=";
    const arr = new Uint32Array(len);
    (window.crypto && crypto.getRandomValues) ? crypto.getRandomValues(arr) : arr.forEach((_, i) => { arr[i] = Math.floor(Math.random() * 1e9); });
    let out = "";
    for (let i = 0; i < len; i++) out += chars[arr[i] % chars.length];
    $("#fPass").value = out;
  }

  function mergeItems(incoming) {
    const byId = new Map(state.items.map((x) => [x.id, x]));
    let added = 0, updated = 0;
    incoming.forEach((it) => {
      if (!it || !it.title) return;
      const id = it.id || uid();
      const prev = byId.get(id);
      if (!prev) {
        byId.set(id, Object.assign({}, it, { id }));
        added++;
      } else if ((it.updatedAt || 0) > (prev.updatedAt || 0)) {
        byId.set(id, Object.assign({}, prev, it, { id }));
        updated++;
      }
    });
    state.items = [...byId.values()];
    return { added, updated };
  }

  function applyImportedData(parsed, mode) {
    const arr = Array.isArray(parsed.items) ? parsed.items : (Array.isArray(parsed) ? parsed : null);
    if (!arr) throw new Error("Il file non contiene voci KeyLink valide");
    if (mode === "replace") {
      state.items = arr.map((x) => Object.assign({}, x, { id: x.id || uid() }));
      toast(`Archivio sostituito (${state.items.length} voci)`);
    } else {
      const { added, updated } = mergeItems(arr);
      toast(`Importate ${added} nuove · ${updated} aggiornate`);
    }
    persistVaultData();
    $("#importModal").hidden = true;
    state.pendingImportRaw = null;
    state.tab = "all";
    render();
  }

  window.__onKeyLinkBackupLoaded = function (b64) {
    try {
      const bytes = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
      const text = new TextDecoder("utf-8").decode(bytes);
      const obj = JSON.parse(text);
      state.pendingImportRaw = text;
      state.pendingImportEnc = obj && obj.format === "keylink-vault-enc";
      $("#importPassWrap").hidden = !state.pendingImportEnc;
      $("#importPass").value = "";
      $("#importErr").hidden = true;
      $("#importModal").hidden = false;
    } catch (e) {
      toast("File di backup non valido");
    }
  };

  function looksLikeUrl(s) {
    return /^(https?:\/\/|www\.)\S+$/i.test(s) || (/^[a-z0-9-]+(\.[a-z0-9-]+)+(\/\S*)?$/i.test(s) && !s.includes("@"));
  }

  function looksLikeEmail(s) {
    return /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(s);
  }

  function titleFromUrl(u) {
    try {
      const full = /^https?:\/\//i.test(u) ? u : "https://" + u;
      return new URL(full).hostname.replace(/^www\./i, "");
    } catch (e) {
      return u;
    }
  }

  function parseSingleBlock(lines, defCat) {
    const it = {
      id: uid(),
      type: "password",
      title: "",
      email: "",
      username: "",
      password: "",
      url: "",
      category: defCat || "Altro",
      fav: false,
      notes: "",
      updatedAt: Date.now(),
    };
    const extra = [];
    const pushNote = (v) => { if (v) extra.push(v); };

    // Handle separator lines like "Mercatorum | mail@x.it | user | pass"
    if (lines.length === 1 && /\s[|;]\s|\t/.test(lines[0])) {
      const parts = lines[0].split(/\s*[|;\t]\s*/).map((x) => x.trim()).filter(Boolean);
      lines = parts;
    }

    lines.forEach((raw) => {
      const line = raw.replace(/^[-*•]+\s+/, "").trim();
      if (!line) return;
      const m = /^([a-zA-ZÀ-ÿ0-9 _/-]{2,22})\s*[:=]\s*(.+)$/.exec(line);
      if (m && !/^https?$/i.test(m[1])) {
        const k = m[1].toLowerCase().trim();
        const v = m[2].trim();
        if (/^(e-?mail|mail|posta)$/.test(k)) it.email = it.email || v;
        else if (/^(user|username|utente|nome utente|id|login|matricola|nick)$/.test(k)) it.username = it.username || v;
        else if (/^(pass|password|pw|pwd|passw|codice|pin|chiave)$/.test(k)) it.password = it.password || v;
        else if (/^(sito|url|link|web|indirizzo)$/.test(k)) {
          if (looksLikeUrl(v)) it.url = /^https?:\/\//i.test(v) ? v : "https://" + v;
          else if (!it.title) it.title = v;
          else pushNote(line);
        } else if (/^(nome|titolo|app|servizio|portale)$/.test(k)) {
          it.title = it.title || v;
        } else if (/^(note|nota|altro)$/.test(k)) {
          pushNote(v);
        } else if (!it.title && !looksLikeEmail(v) && !looksLikeUrl(v)) {
          // e.g. "Netflix: miaPass123" or "Sito: roberta@mail.it"
          it.title = m[1].trim();
          if (looksLikeEmail(v)) it.email = v;
          else it.password = v;
        } else {
          pushNote(line);
        }
        return;
      }

      if (looksLikeUrl(line)) {
        const norm = /^https?:\/\//i.test(line) ? line : "https://" + line;
        if (!it.url) it.url = norm;
        else pushNote(norm);
      } else if (looksLikeEmail(line)) {
        if (!it.email) it.email = line;
        else if (!it.username) it.username = line;
        else pushNote(line);
      } else if (!it.title) {
        it.title = line;
      } else if (!it.username && !it.password && /\s/.test(line) === false && !it.email) {
        it.username = line;
      } else if (!it.password && !/\s/.test(line)) {
        it.password = line;
      } else if (!it.username && !it.password) {
        it.username = line;
      } else if (!it.password) {
        it.password = line;
      } else {
        pushNote(line);
      }
    });

    if (!it.title && it.url) it.title = titleFromUrl(it.url);
    if (!it.title && it.email) it.title = it.email;
    if (!it.title) return null;

    if (!it.password && !it.email && !it.username && it.url) {
      it.type = "link";
    }
    it.notes = extra.join("\n");
    return it;
  }

  function parseNotesText(rawText, defCat) {
    const text = String(rawText || "").replace(/\r/g, "").trim();
    if (!text) return [];
    const blocks = text.split(/\n\s*\n+/).map((b) => b.split("\n").map((l) => l.trim()).filter(Boolean)).filter((b) => b.length);
    const out = [];
    blocks.forEach((lines) => {
      // If a block is purely a list of separate URLs, make one link card per URL
      if (lines.length > 1 && lines.every((l) => looksLikeUrl(l.replace(/^[-*•]+\s+/, "")))) {
        lines.forEach((l) => {
          const item = parseSingleBlock([l], defCat);
          if (item) out.push(item);
        });
        return;
      }
      // If a block is purely one-line separated entries, split line by line
      if (lines.length > 1 && lines.every((l) => /\s[|;]\s|\t/.test(l))) {
        lines.forEach((l) => {
          const item = parseSingleBlock([l], defCat);
          if (item) out.push(item);
        });
        return;
      }
      const item = parseSingleBlock(lines, defCat);
      if (item) out.push(item);
    });
    return out;
  }

  function openNotesImporter() {
    $("#notesInput").value = "";
    $("#notesPreview").hidden = true;
    $("#notesPreview").textContent = "";
    $("#btnConfirmNotes").disabled = true;
    state.parsedNotes = [];
    $("#notesModal").hidden = false;
    setTimeout(() => $("#notesInput").focus(), 40);
  }

  function refreshNotesPreview() {
    const items = parseNotesText($("#notesInput").value, $("#notesCat").value);
    state.parsedNotes = items;
    const box = $("#notesPreview");
    box.textContent = "";
    if (!items.length) {
      box.hidden = true;
      $("#btnConfirmNotes").disabled = true;
      return;
    }
    const pCnt = items.filter((x) => x.type === "password").length;
    const lCnt = items.filter((x) => x.type === "link").length;
    const summary = document.createElement("div");
    summary.style.fontWeight = "700";
    summary.textContent = `Trovate ${pCnt} password e ${lCnt} link:`;
    box.append(summary);

    items.forEach((it) => {
      const row = document.createElement("div");
      row.className = "np-item";
      const parts = [];
      if (it.email) parts.push("Email: " + it.email);
      if (it.username) parts.push("User: " + it.username);
      if (it.password) parts.push("Pass: ••••");
      if (it.url) parts.push(it.url);
      row.innerHTML = `<div class="np-head">${esc(it.title)} <span class="badge">${it.type === "password" ? "Password" : "Link"}</span></div>`
        + (parts.length ? `<div class="np-meta">${esc(parts.join(" · "))}</div>` : "");
      box.append(row);
    });
    box.hidden = false;
    $("#btnConfirmNotes").disabled = false;
    $("#btnConfirmNotes").textContent = `Importa (${items.length})`;
  }

  window.__onAndroidBack = function () {
    if (!$("#editModal").hidden) { closeEditModal(); return true; }
    if (!$("#notesModal").hidden) { $("#notesModal").hidden = true; return true; }
    if (!$("#importModal").hidden) { $("#importModal").hidden = true; return true; }
    if (state.tab !== "all") { state.tab = "all"; render(); return true; }
    return false;
  };

  function bindEvents() {
    $("#btnTheme").onclick = () => applyTheme(document.documentElement.dataset.theme !== "dark");

    $("#searchInput").oninput = (e) => {
      state.q = e.target.value;
      $("#btnClearSearch").hidden = !state.q;
      render();
    };
    $("#btnClearSearch").onclick = () => {
      state.q = "";
      $("#searchInput").value = "";
      $("#btnClearSearch").hidden = true;
      render();
    };

    document.querySelectorAll(".tab").forEach((b) => {
      b.onclick = () => { state.tab = b.dataset.tab; render(); };
    });

    $("#fabAdd").onclick = () => openModal(state.tab === "link" ? "link" : "password", null);
    $("#btnCloseModal").onclick = closeEditModal;
    $("#btnCancelEntry").onclick = closeEditModal;

    document.querySelectorAll("#typeSwitch .seg-btn").forEach((b) => {
      b.onclick = () => setFormType(b.dataset.type);
    });

    $("#btnGenPass").onclick = () => {
      $("#genOpts").hidden = false;
      generatePassword();
    };
    $("#genLen").oninput = () => {
      $("#lenVal").textContent = $("#genLen").value;
      generatePassword();
    };
    $("#genNum").onchange = generatePassword;
    $("#genSym").onchange = generatePassword;

    $("#entryForm").onsubmit = (e) => {
      e.preventDefault();
      const title = $("#fTitle").value.trim();
      if (!title) return;
      let url = $("#fUrl").value.trim();
      if (url && !/^https?:\/\//i.test(url)) url = "https://" + url;

      const entry = {
        id: state.editingId || uid(),
        type: state.formType,
        title,
        email: state.formType === "password" ? $("#fEmail").value.trim() : "",
        username: state.formType === "password" ? $("#fUser").value.trim() : "",
        password: state.formType === "password" ? $("#fPass").value : "",
        url,
        category: $("#fCat").value || "Altro",
        fav: $("#fFav").checked,
        notes: $("#fNotes").value.trim(),
        updatedAt: Date.now(),
      };

      const idx = state.items.findIndex((x) => x.id === entry.id);
      if (idx >= 0) state.items[idx] = entry;
      else state.items.unshift(entry);

      persistVaultData();
      closeEditModal();
      toast("Salvato");
      render();
    };

    $("#btnDeleteEntry").onclick = () => {
      if (!state.editingId) return;
      state.items = state.items.filter((x) => x.id !== state.editingId);
      persistVaultData();
      closeEditModal();
      toast("Voce eliminata");
      render();
    };

    $("#btnToggleBackupPass").onclick = () => {
      const inp = $("#backupPass");
      const show = inp.type === "password";
      inp.type = show ? "text" : "password";
      $("#btnToggleBackupPass").textContent = show ? "Nascondi" : "Mostra";
    };

    const runExport = (share) => {
      const payload = persistVaultData();
      const pw = $("#backupPass").value;
      if (native && native.exportBackup) {
        native.exportBackup(payload, pw, share);
      } else {
        const blob = new Blob([payload], { type: "application/json" });
        const a = document.createElement("a");
        a.href = URL.createObjectURL(blob);
        a.download = "KeyLink-Backup.json";
        a.click();
      }
    };
    $("#btnExportFile").onclick = () => runExport(false);
    $("#btnShareBackup").onclick = () => runExport(true);

    $("#btnImportBackup").onclick = () => {
      if (native && native.pickBackupToImport) {
        native.pickBackupToImport();
      } else {
        const inp = document.createElement("input");
        inp.type = "file";
        inp.accept = ".json,.klvault";
        inp.onchange = async () => {
          if (!inp.files[0]) return;
          const text = await inp.files[0].text();
          const b64 = btoa(unescape(encodeURIComponent(text)));
          window.__onKeyLinkBackupLoaded(b64);
        };
        inp.click();
      }
    };

    $("#btnCloseImport").onclick = () => { $("#importModal").hidden = true; };

    const finishImport = (mode) => {
      try {
        let jsonText = state.pendingImportRaw;
        if (state.pendingImportEnc) {
          const pw = $("#importPass").value;
          if (!pw) { $("#importErr").textContent = "Inserisci la password del backup"; $("#importErr").hidden = false; return; }
          if (!native || !native.decryptBackup) throw new Error("Decrittazione disponibile nell'app Android");
          const res = JSON.parse(native.decryptBackup(state.pendingImportRaw, pw));
          if (!res.ok) { $("#importErr").textContent = res.error || "Password errata"; $("#importErr").hidden = false; return; }
          jsonText = res.data;
        }
        applyImportedData(JSON.parse(jsonText), mode);
      } catch (e) {
        $("#importErr").textContent = e.message || "Errore lettura backup";
        $("#importErr").hidden = false;
      }
    };
    $("#btnImportMerge").onclick = () => finishImport("merge");
    $("#btnImportReplace").onclick = () => finishImport("replace");

    if ($("#btnCheckUpdates")) {
      $("#btnCheckUpdates").onclick = () => {
        if (native && native.checkForUpdates) native.checkForUpdates(true);
        else toast("Funzione disponibile nell'app Android");
      };
    }

    if ($("#btnOpenNotesImport")) $("#btnOpenNotesImport").onclick = openNotesImporter;
    if ($("#btnCloseNotes")) $("#btnCloseNotes").onclick = () => { $("#notesModal").hidden = true; };
    if ($("#btnCancelNotes")) $("#btnCancelNotes").onclick = () => { $("#notesModal").hidden = true; };
    if ($("#btnAnalyzeNotes")) $("#btnAnalyzeNotes").onclick = refreshNotesPreview;
    if ($("#notesInput")) $("#notesInput").oninput = () => {
      clearTimeout(refreshNotesPreview._t);
      refreshNotesPreview._t = setTimeout(refreshNotesPreview, 180);
    };
    if ($("#notesCat")) $("#notesCat").onchange = refreshNotesPreview;
    if ($("#btnConfirmNotes")) $("#btnConfirmNotes").onclick = () => {
      if (!state.parsedNotes.length) return;
      state.items = [...state.parsedNotes, ...state.items];
      persistVaultData();
      const cnt = state.parsedNotes.length;
      state.parsedNotes = [];
      $("#notesModal").hidden = true;
      state.tab = "all";
      render();
      toast(`Importate ${cnt} voci dalle Note!`);
    };
  }

  function init() {
    let savedTheme = "light";
    try { savedTheme = localStorage.getItem(THEME_KEY) || "light"; } catch (e) {}
    applyTheme(savedTheme === "dark");
    loadVaultData();
    bindEvents();
    render();
  }

  init();
})();
