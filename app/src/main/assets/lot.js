(function (job, s) {
  var D = [];
  (function walk(d) {
    D.push(d);
    [].forEach.call(d.querySelectorAll('frame,iframe'), function (f) {
      try { if (f.contentDocument) walk(f.contentDocument); } catch (e) {}
    });
  })(document);
  // Ignores a page we already submitted, until the new one loads.
  function get(id) {
    for (var i = 0; i < D.length; i++) {
      var e = D[i].getElementById(id);
      if (e && !D[i].lotSent) return e;
    }
    return null;
  }
  function submit(e) { e.ownerDocument.lotSent = true; e.click(); }
  function fill(e, v) {
    e.value = v;
    ['input', 'change'].forEach(function (t) { e.dispatchEvent(new Event(t, { bubbles: true })); });
  }
  function moved() { s.tick = (s.tick || 0) + 1; return s; }
  var F = 'CustomAgentRDAccountFG.', n = job.length;

  function messages() {
    var out = [];
    D.forEach(function (d) {
      if (!d.lotSent) [].forEach.call(d.querySelectorAll('[id^="errorlink"]'), function (a) {
        out.push({ text: a.parentNode.textContent.trim(), ok: !!a.closest('.greenbg') });
      });
    });
    return out;
  }
  function stop(m) { s.note = m; s.stop = true; return s; }

  if (s.phase === 'fix') {
    // The portal may refresh only part of the page here, so this flow follows its own
    // steps and does not wait for a whole new page.
    var A = 'CustomAgentAslaasNoFG.', cur = s.fix[s.k];
    var good = /record\s+(inserted|updated)\s+successfully/i;
    var shown = function (fresh) {
      return D.some(function (d) { return d.body && !(fresh && d.lotSent) && good.test(d.body.textContent); });
    };
    var bad = messages().filter(function (m) { return !m.ok && !good.test(m.text) && s.loaded; })[0];
    if (bad) return stop(cur.no + ': ' + bad.text);
    if (s.pause) { // wait, then go to the next account
      if (--s.pause) return moved();
      D.forEach(function (d) {
        d.lotSent = false;
        [].forEach.call(d.querySelectorAll('.greenbg'), function (e) { e.remove(); });
        ['Update ASLAAS Number', 'Accounts'].forEach(function (id) {
          var e = d.getElementById(id);
          if (e) e.lotClicked = false;
        });
      });
      s.sent = s.loaded = false; s.k++; s.reopen = true;
      if (s.k >= s.fix.length) s.phase = n ? 'menu' : 'done';
      return moved();
    }
    if (s.reopen) { // open a fresh form for the next account
      var again = get('Update ASLAAS Number');
      if (again) again.click();
      s.reopen = false; s.hold = 3;
      return moved();
    }
    if (s.hold) { s.hold--; return moved(); }
    if (s.loaded && (shown(true) || (s.clean && shown(false)))) {
      s.saved = cur; s.pause = 3; // the app and sheet are updated now
      return moved();
    }
    if (s.sent) return s;
    if (s.loaded) {
      var ok = get('ADD_FIELD_SUBMIT');
      if (!ok) return s;
      submit(ok); s.sent = true;
      return moved();
    }
    var acc = get(A + 'RD_ACC_NO'), num = get(A + 'ASLAAS_NO'), load = get('LOAD_CONFIRM_PAGE');
    if (acc && num && load) {
      s.clean = !shown(false);
      fill(acc, cur.no); fill(num, cur.a); load.click(); s.loaded = true;
      return moved();
    }
    var l = get('Update ASLAAS Number') || get('Accounts');
    if (l && !l.lotClicked) { l.lotClicked = true; l.click(); }
    return s;
  }

  // After saving: pay, read the reference number, then download its report.
  if (s.phase === 'pay') {
    var pay = get('PAY_ALL_SAVED_INSTALLMENTS');
    if (!pay) return s;
    s.phase = 'ref';
    s.note = 'No payment message was seen. Check Reports on the portal BEFORE paying again.';
    submit(pay);
    return moved();
  }
  if (s.phase === 'ref') {
    var re0 = /Payment successful\.?\s*Your payment reference number is\s*(C\d+)/i, found = null;
    D.forEach(function (d) { if (d.body) found = found || d.body.textContent.match(re0); });
    if (!found) {
      var fail = messages().filter(function (m) { return !m.ok && !/success/i.test(m.text); })[0];
      return fail ? stop(fail.text) : s;
    }
    D.forEach(function (d) { d.lotSent = false; });
    s.ref = s.copy = found[1]; s.phase = 'report';
    return moved();
  }
  if (s.phase === 'report') {
    if (s.manual) { // started from Settings: open Accounts first
      var menu = get('Accounts');
      if (!menu) return s;
      menu.click(); s.manual = false;
      return moved();
    }
    var rep = get('Reports');
    if (!rep) return s;
    s.phase = 'search'; rep.click();
    return moved();
  }
  if (s.phase === 'search') {
    var num0 = get(F + 'EBANKING_REF_NUMBER'), st = get(F + 'INSTALLMENT_STATUS'), go = get('SearchBtn');
    if (!num0 || !st || !go) return s;
    fill(num0, s.ref); fill(st, 'SUC');
    if (s.day) {
      var from = get(F + 'REPORT_DATE_FROM'), to = get(F + 'REPORT_DATE_TO');
      if (!from || !to) return s;
      fill(from, s.day); fill(to, s.until || s.day);
    }
    s.phase = 'format'; submit(go);
    return moved();
  }
  if (s.phase === 'format') {
    var out = get(F + 'OUTFORMAT'), gen = get('GENERATE_REPORT');
    var none = messages().filter(function (m) { return !m.ok; })[0];
    if (none) return stop(none.text + ' Check the reference number and date.');
    if (!out || !gen) {
      var err = messages().filter(function (m) { return !m.ok; })[0];
      return err ? stop(err.text) : s;
    }
    fill(out, '4');
    var form = gen.form;
    if (!form) return stop('Report form not found.');
    window.lotFile = null;
    // Send the form once ourselves and keep the reply as the file.
    var grab = function (e) {
      if (e) e.preventDefault();
      if (grab.sent) return;
      grab.sent = true;
      var w = form.ownerDocument.defaultView, body = new w.URLSearchParams(new w.FormData(form)), name = s.ref + '.xls';
      if (gen.name) body.set(gen.name, gen.value);
      var fail = function (m) { window.lotFile = { error: m }; };
      w.fetch(form.action, { method: 'POST', body: body, credentials: 'same-origin' }).then(function (r) {
        var cd = r.headers.get('content-disposition') || '', m = cd.match(/filename="?([^";]+)/i);
        if (!r.ok || !/attachment|filename/i.test(cd)) return fail('The portal did not send a file. Download it from Reports, reference ' + s.ref);
        return r.blob().then(function (b) {
          var fr = new w.FileReader();
          fr.onload = function () {
            window.lotFile = { name: m ? m[1] : name, mime: b.type || 'application/vnd.ms-excel', data: fr.result.split(',')[1] };
          };
          fr.readAsDataURL(b);
        });
      }).catch(function (x) { fail('Download failed: ' + x.message); });
    };
    form.addEventListener('submit', grab);
    form.submit = function () { grab(); };
    s.phase = 'save'; gen.click();
    return moved();
  }
  if (s.phase === 'save') {
    if (!window.lotFile) return s;
    if (window.lotFile.error) return stop(window.lotFile.error);
    s.file = window.lotFile; s.phase = 'done';
    return moved();
  }

  if (s.phase === 'menu') {
    var box = get(F + 'ACCOUNT_NUMBER_FOR_SEARCH');
    if (box) {
      var mode = get(F + 'PAY_MODE_SELECTED_FOR_TRN'), search = get('Button3087042');
      if (!mode || !search) return s;
      mode.click();
      fill(box, job.map(function (x) { return x.no; }).join(','));
      submit(search);
      s.phase = 'select'; s.page = 0;
      return moved();
    }
    var link = get('Agent Enquire & Update Screen') || get('Accounts');
    if (link && !link.lotClicked) { link.lotClicked = true; link.click(); }
    return s;
  }

  if (s.phase === 'select' || s.phase === 'rows') {
    // Read the whole page: the warning is not always inside an errorlink box.
    var missing = [];
    D.forEach(function (d) {
      if (d.lotSent || !d.body) return;
      var re = /ASLAAS\s+Number\s+is\s+not\s+updated\s+for\s+RD\s+Account\s+number\s*([\d,\s]+)/gi, m;
      while ((m = re.exec(d.body.textContent))) m[1].split(/\D+/).forEach(function (x) {
        if (x.length >= 11 && missing.indexOf(x) < 0) missing.push(x);
      });
    });
    if (missing.length) { s.phase = 'aslaas'; s.missing = missing; return s; }
  }

  if (s.phase === 'select') {
    var errs = messages().filter(function (m) { return !m.ok; });
    if (errs.length) {
      var miss = [];
      errs.forEach(function (m) {
        var hit = /ASLAAS Number is not updated/i.test(m.text) && m.text.match(/\d{11,12}/g);
        (hit || []).forEach(function (x) { if (miss.indexOf(x) < 0) miss.push(x); });
      });
      if (!miss.length) return stop(errs[0].text);
      s.phase = 'aslaas'; s.missing = miss;
      return s;
    }
    var from = s.page * 10, to = Math.min(n, from + 10), boxes = [];
    for (var i = from; i < to; i++) {
      var c = get(F + 'SELECT_INDEX_ARRAY[' + i + ']');
      if (!c) return s;
      boxes.push(c);
    }
    // Give the refreshed page about 3 seconds to show any error before going on.
    s.looks = (s.looks || 0) + 1;
    if (s.looks < 3) return s;
    s.looks = 0;
    var btn = get(to < n ? 'Action.AgentRDActSummaryAllListing.GOTO_NEXT__' : 'Button26553257');
    if (!btn) return s;
    boxes.forEach(function (c) { if (!c.checked) c.click(); });
    submit(btn);
    if (to < n) s.page++; else { s.phase = 'rows'; s.row = 0; }
    return moved();
  }

  function note(m) { s.note = m; return s; }
  var bare = function (v) { return String(v).replace(/\D/g, '').replace(/^0+/, ''); };
  if (D.some(function (d) { return d.lotSent; })) return note('Save/Next was clicked but no new page loaded.');
  s.done = s.done || [];
  var row = s.done.length;
  // The tr with this id that holds a radio button, and the lot entry for its account number.
  function at(id) {
    for (var i = 0; i < D.length; i++) {
      var trs = D[i].querySelectorAll('tr[id="' + id + '"]');
      for (var k = 0; k < trs.length; k++) {
        var r = trs[k].querySelector('[id="' + F + 'SELECTED_INDEX"]');
        if (!r) continue;
        var cells = [].map.call(trs[k].cells, function (c) { return bare(c.textContent); });
        var x = job.filter(function (j) { return cells.indexOf(bare(j.no)) >= 0; })[0];
        return { radio: r, item: x };
      }
    }
    return null;
  }
  var hit = at(row);
  if (!hit && row >= 10) { // in case the ids start again at 0 on the next page
    var again = at(row % 10);
    if (again && again.item && s.done.indexOf(bare(again.item.no)) < 0) hit = again;
  }
  if (!hit) {
    var next = get('Action.SelectedAgentRDActSummaryListing.GOTO_NEXT__');
    if (!next) return note('No row with id ' + row + ' and a radio button was found.');
    submit(next);
    return moved();
  }
  var radio = hit.radio, item = hit.item;
  if (!item) return note('The account number in row ' + row + ' is not in this lot.');
  if (s.done.indexOf(bare(item.no)) >= 0) return note('Row ' + row + ' repeats an account already saved.');
  // Select first, fill on the next look (the click may reload the page).
  if (!radio.checked) { radio.click(); return note('Could not select the account radio button.'); }
  var doc = radio.ownerDocument;
  var field = get(F + 'RD_INSTALLMENT_NO') || doc.getElementsByName(F + 'RD_INSTALLMENT_NO')[0];
  if (!field) return note('Installment box not found.');
  var save = get('Button26553257') || [].filter.call(doc.querySelectorAll('input,button'), function (b) {
    return b.type !== 'text' && (b.value || b.textContent).trim() === 'Save';
  })[0];
  if (!save) return note('Button26553257 was not found.');
  fill(field, item.n);
  submit(save);
  s.done.push(bare(item.no));
  if (s.done.length >= n) s.phase = 'pay';
  return moved();
})
