// Card table behaviour: hover previews and tick-to-own.
//
// A plain-script port of the original static/ui.js (ES5 IIFE), kept as
// behaviour rather than implementation: this is the progressive enhancement
// over the Hiccup-rendered table, and every screen works without it.
//
// Two kinds of control carry the same four numbers. Collection is a tick,
// because a collection holds one of each card in each finish; play is a
// number, because a deck can want four. Every helper below asks which kind a
// field is rather than assuming a number input exists for it.
(function () {
  'use strict';

  var TICKS = ['collection', 'collection_foil'];
  var COUNTS = ['playable', 'playable_foil'];
  var FIELDS = TICKS.concat(COUNTS);

  // The Cardmarket grade beside each collection tick, keyed by the count it
  // describes. Saved with the counts rather than on its own: one row is one
  // holding, and the API writes it whole.
  var GRADES = { collection: 'condition', collection_foil: 'condition_foil' };
  var GRADE_COLUMNS = Object.keys(GRADES);

  // The page shell's csrf token, injected as a <meta> into every signed-in
  // page. The API save carries it in a header, like every other write here.
  function csrfToken() {
    var meta = document.querySelector('meta[name="csrf-token"]');
    return meta ? meta.getAttribute('content') : '';
  }

  // ---- hover preview -------------------------------------------------------
  // A JS popover rather than a CSS one because the tables scroll inside a
  // panel, and an absolutely-positioned child would be clipped by it.
  var box = document.getElementById('preview');
  if (box) {
    var previewImg = box.querySelector('img');
    var currentSrc = null;

    function place(e) {
      var w = 240, h = 340, pad = 16;
      var x = e.clientX + pad;
      var y = e.clientY - h / 2;
      if (x + w > window.innerWidth) x = e.clientX - w - pad;
      y = Math.max(pad, Math.min(y, window.innerHeight - h - pad));
      box.style.left = x + 'px';
      box.style.top = y + 'px';
    }

    document.addEventListener('mouseover', function (e) {
      var a = e.target.closest('[data-image]');
      if (!a || !a.dataset.image) return;
      if (currentSrc !== a.dataset.image) {
        currentSrc = a.dataset.image;
        previewImg.src = currentSrc;
      }
      place(e);
      box.hidden = false;
    });
    document.addEventListener('mousemove', function (e) { if (!box.hidden) place(e); });
    document.addEventListener('mouseout', function (e) {
      if (e.target.closest('[data-image]')) box.hidden = true;
    });
  }

  // ---- row helpers ---------------------------------------------------------
  function num(row, field) {
    return row.querySelector('input[type="number"][name="' + field + '"]');
  }
  function tick(row, field) { return row.querySelector('.tickbox[data-role="' + field + '"]'); }

  // The one reading of a field, whichever control carries it: a tick is worth
  // one, a number is worth what it says.
  function value(row, field) {
    var box = tick(row, field);
    if (box) return box.checked ? 1 : 0;
    var input = num(row, field);
    return input ? (+input.value || 0) : 0;
  }
  function setValue(row, field, n) {
    var box = tick(row, field);
    if (box) box.checked = n > 0;
    else { var input = num(row, field); if (input) input.value = n; }
  }

  function grade(row, column) {
    return row.querySelector('select[name="' + column + '"]');
  }

  // A grade describes a copy you hold, and the server drops one whose copy has
  // gone. Greying it out in step with the tick is that same rule said in
  // advance, instead of letting a pick be made and then quietly undone.
  function syncGrades(row) {
    GRADE_COLUMNS.forEach(function (field) {
      var select = grade(row, GRADES[field]);
      if (select) select.disabled = value(row, field) === 0;
    });
  }

  // Snapshots are taken before the browser has changed anything -- on
  // mousedown and keydown rather than on `change`, which fires after a box has
  // already flipped. Reading a tick afterwards would record the new state as
  // the old one, and a failed save would then roll back to what it was trying
  // to write.
  function snapshot(row) {
    var snap = { counts: {}, grades: {} };
    FIELDS.forEach(function (f) { snap.counts[f] = value(row, f); });
    GRADE_COLUMNS.forEach(function (column) {
      var select = grade(row, column);
      if (select) snap.grades[column] = select.value;
    });
    return snap;
  }
  function restore(row, snap) {
    FIELDS.forEach(function (f) { setValue(row, f, snap.counts[f]); });
    GRADE_COLUMNS.forEach(function (column) {
      var select = grade(row, column);
      if (select) select.value = snap.grades[column];
    });
    markStatus(row);
    syncGrades(row);
  }

  // Green once a collection copy exists in either finish, red while the only
  // copies are playable ones. Mirrors the classes the template renders, so a
  // ticked row and a reloaded page agree.
  function markStatus(row) {
    var collected = value(row, 'collection') + value(row, 'collection_foil');
    var played = value(row, 'playable') + value(row, 'playable_foil');
    row.classList.toggle('vault-row-collected', collected > 0);
    row.classList.toggle('vault-row-playonly', collected === 0 && played > 0);
  }

  // ---- saving --------------------------------------------------------------
  // One in-flight request per row, chained. Ticking two boxes in quick
  // succession sends two overlapping writes that each carry all four counts,
  // so without sequencing the slower response can clobber the faster one.
  var queues = new WeakMap();

  // The one field name, whichever spelling it answers under: the view writes
  // snake_case names on its controls, the API answers in kebab-case keys.
  function pick(obj, field) {
    var v = obj[field];
    if (v === undefined) v = obj[field.replace(/_/g, '-')];
    return v;
  }
  // The snake_case key a field answer is stored under.
  function fieldKey(obj, field) {
    return obj[field] !== undefined ? field : field.replace(/_/g, '-');
  }

  function save(row) {
    var prev = queues.get(row) || Promise.resolve();
    var next = prev.catch(function () {}).then(function () {
      var body = { card_id: row.dataset.cardId };
      FIELDS.forEach(function (f) { body[f] = value(row, f); });
      GRADE_COLUMNS.forEach(function (column) {
        var select = grade(row, column);
        if (select) body[column] = select.value;
      });
      return fetch('/app/api/holding', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json',
                   'X-CSRF-Token': csrfToken() },
        body: JSON.stringify(body),
      }).then(function (r) {
        if (r.ok) return r.json();
        // The one failure worth naming is a database the app cannot write to,
        // which the API reports as a message. Carry it up so the row can say
        // what is wrong instead of just springing back.
        return r.json().catch(function () { return {}; }).then(function (body) {
          var err = new Error('save failed: ' + r.status);
          err.detail = body.error;
          throw err;
        });
      }).then(function (d) {
        FIELDS.forEach(function (f) { setValue(row, f, pick(d.counts || {}, f)); });
        // The grades come back from the server, not from what was sent: it
        // clears the grade of a copy just given up, and the row has to show
        // that rather than the pick that no longer applies.
        GRADE_COLUMNS.forEach(function (column) {
          var select = grade(row, column);
          if (select && d.conditions) select.value = pick(d.conditions, column) || '';
        });
        syncGrades(row);
        var total = row.querySelector('.vault-owned-total');
        if (total) total.textContent = d['owned-total'] || '';
        var valueCell = row.querySelector('.vault-value');
        if (valueCell) valueCell.textContent = d['value-text'];
        markStatus(row);
        row.classList.remove('vault-save-error');
        row.removeAttribute('title');
      });
    });
    queues.set(row, next);
    return next;
  }

  // A silent failure in a tick list is the worst case: you would believe cards
  // are recorded when they are not. Roll the row back and mark it.
  function saveOrRevert(row, before) {
    save(row).catch(function (err) {
      restore(row, before);
      row.classList.add('vault-save-error');
      row.title = (err && err.detail) ||
        'Not saved — check the app is still running, then try again.';
    });
  }

  // ---- deck lists ----------------------------------------------------------
  // A deck quantity is a plain form, submitted on change rather than fetched.
  // Deck edits are one at a time and a reload is cheap, so there is no
  // optimistic state here to get out of step with the database. The Save button
  // beside each input is the no-JS path.
  document.addEventListener('change', function (e) {
    if (!e.target.classList.contains('deckqty')) return;
    var form = e.target.form;
    if (!form) return;
    // No submitter, so the server sees no `action` and applies its default of
    // setting the count -- which is exactly what changing the number means.
    if (form.requestSubmit) form.requestSubmit();
    else form.submit();
  });

  // ---- interactions --------------------------------------------------------
  // What the row held before the edit, captured while it is still true. Both
  // listeners run before the browser applies the change, so this is the state a
  // failed save has to come back to.
  var pending = new WeakMap();

  function savable(target) {
    return target.classList.contains('tickbox')
      || target.classList.contains('gradebox')
      || FIELDS.indexOf(target.name) !== -1;
  }

  function remember(e) {
    var row = e.target.closest('tr[data-card-id]');
    if (!row) return;
    // Only the controls that can be saved. Without this, clicking a card name
    // would leave a snapshot behind that no `change` ever clears, and a later
    // edit nothing saw would roll back to that unrelated moment.
    if (!savable(e.target)) return;
    // Typing 34 into a count is two keystrokes, and the second must not record
    // the half-typed 3 as what the row held before. Only the first keystroke on
    // a control snapshots; the next `change` clears it again.
    var held = pending.get(row);
    if (held && held.target === e.target) return;
    pending.set(row, { target: e.target, snap: snapshot(row) });
  }
  document.addEventListener('mousedown', remember);
  document.addEventListener('keydown', remember);

  document.addEventListener('change', function (e) {
    var target = e.target;
    var row = target.closest('tr[data-card-id]');
    if (!row) return;
    if (!savable(target)) return;

    // A control can also be changed in ways neither listener saw -- a form
    // autofill, say. Falling back to the current reading still saves; it only
    // costs the rollback its accuracy, which beats not saving at all.
    var held = pending.get(row);
    var before = held ? held.snap : snapshot(row);
    pending.delete(row);
    markStatus(row);
    syncGrades(row);
    saveOrRevert(row, before);
  });

  // The grade boxes are rendered enabled so that a row without JavaScript can
  // be ticked and graded in one submit. Once this is running each control saves
  // on its own, so they can follow their ticks from the start.
  Array.prototype.forEach.call(
    document.querySelectorAll('tr[data-card-id]'), syncGrades
  );
})();
