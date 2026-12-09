/* @ds-bundle: {"format":4,"namespace":"Reprise","components":[{"name":"Button"},{"name":"Panel"},{"name":"Field"},{"name":"NumericField"},{"name":"EmptyState"},{"name":"Skeleton"},{"name":"PlateChip"},{"name":"SetRow"},{"name":"ExerciseCard"},{"name":"RestTimerBar"},{"name":"WeightEntry"},{"name":"PlateCalculator"},{"name":"RecordList"},{"name":"OfflineIndicator"},{"name":"NavBar"}]} */
(function () {
  var React = window.React, h = React.createElement;
  function cx() { return Array.prototype.filter.call(arguments, Boolean).join(' '); }

  // Button — same API as web/src/components/ui/Button.tsx: variant primary|secondary|ghost, type defaults to "button".
  function Button(p) {
    var variant = p.variant || 'primary', rest = Object.assign({}, p);
    delete rest.variant; delete rest.className; delete rest.children; delete rest.size;
    return h('button', Object.assign({}, rest, {
      type: p.type || 'button', 'data-variant': variant,
      className: cx('rp-btn', 'rp-btn-' + variant, p.size === 'lg' && 'rp-btn-lg', p.className)
    }), p.children);
  }

  // Panel — the surface block: hairline + value step, square, never a shadow.
  function Panel(p) {
    var as = p.as || 'div', rest = Object.assign({}, p);
    delete rest.as; delete rest.className; delete rest.children; delete rest.live;
    return h(as, Object.assign({}, rest, { className: cx('rp-panel', p.live && 'rp-panel-live', p.className) }), p.children);
  }

  // Field — label / control / hint / error; the control arrives as a render prop that receives {id, describedBy}.
  function Field(p) {
    var id = React.useId(), hintId = id + '-hint', errorId = id + '-error';
    var d = [p.hint !== undefined ? hintId : null, p.error !== undefined ? errorId : null].filter(Boolean).join(' ');
    return h('div', { className: 'rp-field' },
      h('label', { htmlFor: id, className: 'rp-field-label' }, p.label),
      p.children({ id: id, describedBy: d === '' ? undefined : d }),
      p.hint !== undefined && h('p', { id: hintId, className: 'rp-field-hint' }, p.hint),
      p.error !== undefined && h('p', { id: errorId, role: 'alert', className: 'rp-field-error' }, p.error));
  }

  // An empty box is ABSENT, never zero (rir: 0 is a set taken to failure).
  function parseValue(raw) {
    if (String(raw).trim() === '') return null;
    var n = Number(raw); return isFinite(n) ? n : null;
  }

  function NumericField(p) {
    return h(Field, { label: p.label, hint: p.hint, error: p.error }, function (f) {
      return h('div', { className: 'rp-num' },
        h('input', {
          id: f.id, 'aria-label': p.ariaLabel, 'aria-describedby': f.describedBy,
          type: 'number', inputMode: 'decimal', min: p.min, max: p.max, step: p.step,
          value: p.value === null || p.value === undefined ? '' : p.value,
          onInput: function (e) { p.onValueChange && p.onValueChange(parseValue(e.currentTarget.value)); },
          onChange: function () {},
          className: cx('rp-num-input', p.error !== undefined && 'rp-num-invalid')
        }),
        p.unit && h('span', { className: 'rp-num-unit', 'aria-hidden': 'true' }, p.unit));
    });
  }

  function EmptyState(p) {
    return h('div', { className: 'rp-empty' },
      h('p', { className: 'rp-empty-title' }, p.title),
      p.action || null);
  }

  // Skeleton — `raised` bars, no shimmer: motion only answers a user action.
  function Skeleton(p) {
    var rows = p.rows || 1, bars = [];
    for (var i = 0; i < rows; i++) bars.push(h('div', { key: i, 'data-skeleton-row': '', className: 'rp-skel-bar' }));
    return h('div', { role: 'status', 'aria-label': p.label || 'Loading', className: 'rp-skel' }, bars);
  }

  // PlateChip — one disc, coloured by mass from the plate scale. Intentional addition (see README).
  var DARK_LABEL = { '15': 1, '5': 1, '1.25': 1 };
  function PlateChip(p) {
    var m = String(p.mass);
    return h('span', {
      className: cx('rp-plate', p.selected && 'rp-plate-selected', p.className),
      style: { background: 'var(--plate-' + m.replace('.', '\\.') + ')', color: DARK_LABEL[m] ? 'var(--plate-label-dark)' : 'var(--plate-label-light)' },
      'data-mass': m
    }, m, p.count ? h('span', { className: 'rp-plate-count' }, '×' + p.count) : null);
  }


  // ---- Screen components (from web/src/components/session, stats, NavBar, OfflineIndicator) ----
  // Presentational: the app's hooks and Dexie reads stay in the app; these take plain data.

  function Icon(p) {
    var paths = ICONS[p.name] || [];
    return h('svg', { viewBox: '0 0 24 24', width: p.size || 20, height: p.size || 20, fill: 'none', stroke: 'currentColor', strokeWidth: 2, strokeLinecap: 'square', 'aria-hidden': 'true', className: p.className },
      paths.map(function (d, i) { return d.charAt(0) === 'R' ? h('rect', { key: i, x: d.split(' ')[1], y: d.split(' ')[2], width: d.split(' ')[3], height: d.split(' ')[4] }) : d.charAt(0) === 'C' ? h('circle', { key: i, cx: d.split(' ')[1], cy: d.split(' ')[2], r: d.split(' ')[3] }) : h('path', { key: i, d: d }); }));
  }
  var ICONS = {
    train: ['M2 12h20', 'M5 7v10', 'M8 9v6', 'M16 9v6', 'M19 7v10'],
    history: ['M4 5h16', 'M4 10h16', 'M4 15h10', 'M4 20h6'],
    exercises: ['R 4 4 16 16', 'M8 9h8', 'M8 13h8', 'M8 17h4'],
    stats: ['M4 20V14', 'M10 20V9', 'M16 20V12', 'M22 20H2', 'M20 20V4'],
    settings: ['M4 6h10', 'M18 6h2', 'M14 3v6', 'M4 12h2', 'M10 12h10', 'M6 9v6', 'M4 18h12', 'M16 15v6'],
    check: ['M4 12.5l5 5L20 6.5'],
    plates: ['R 3 4 5 16', 'R 10 7 4 10', 'M14 12h8'],
    timer: ['C 12 13 8', 'M12 13V8', 'M9 2h6'],
    offline: ['M2 8.5a15 15 0 0 1 20 0', 'M5.5 12.5a10 10 0 0 1 13 0', 'M9 16.5a5 5 0 0 1 6 0', 'M3 3l18 18']
  };

  function fmtKg(v) { return v === null || v === undefined ? '—' : String(v); }

  // SetRow — one line of the set ledger: index | weight | reps | check. state: done | live | pending.
  function SetRow(p) {
    var state = p.state || 'pending';
    return h('div', { className: 'rp-set rp-set-' + state, 'data-state': state },
      h('span', { className: 'rp-set-i' }, p.index),
      h('span', { className: 'rp-set-w' }, fmtKg(p.weightKg), h('span', { className: 'rp-set-u' }, 'kg')),
      h('span', { className: 'rp-set-r' }, p.reps === null || p.reps === undefined ? (state === 'live' ? h('span', { className: 'rp-caret' }) : '—') : p.reps,
        p.reps !== null && p.reps !== undefined ? h('span', { className: 'rp-set-u' }, 'reps') : null),
      state === 'done' ? h('span', { className: 'rp-set-c', 'aria-label': 'Done' }, h(Icon, { name: 'check', size: 18 }))
        : h('button', { type: 'button', className: 'rp-set-btn', onClick: p.onComplete, 'aria-label': 'Complete set ' + p.index, disabled: p.readOnly }, h(Icon, { name: 'check', size: 20 })));
  }

  // ExerciseCard — an exercise and its ledger. The first not-done set is live when `live` is set.
  function ExerciseCard(p) {
    var sets = p.sets || [], liveAt = -1;
    if (p.live) for (var i = 0; i < sets.length; i++) if (!sets[i].done) { liveAt = i; break; }
    return h('section', { className: cx('rp-ex', p.live && 'rp-ex-live') },
      h('header', { className: 'rp-ex-head' },
        h('div', null,
          p.eyebrow && h('div', { className: 'rp-eyebrow' }, p.eyebrow),
          h('h2', { className: 'rp-ex-name' }, p.name)),
        p.target && h('span', { className: 'rp-ex-target' }, p.target)),
      h('div', { className: 'rp-ledger' }, sets.map(function (s, i) {
        return h(SetRow, { key: i, index: i + 1, weightKg: s.weightKg, reps: s.reps, state: s.done ? 'done' : i === liveAt ? 'live' : 'pending', onComplete: p.onComplete && function () { p.onComplete(i); } });
      })),
      p.note && h('p', { className: 'rp-ex-note' }, p.note),
      p.onAddSet && h('button', { type: 'button', className: 'rp-dashed', onClick: p.onAddSet }, 'Add set'));
  }

  // RestTimerBar — pinned to the bottom edge during rest. `1:05`, never `1:5`.
  function clock(t) { t = Math.max(0, Math.round(t)); return Math.floor(t / 60) + ':' + String(t % 60).padStart(2, '0'); }
  function RestTimerBar(p) {
    if (p.running === false) return null;
    var pct = p.total ? Math.max(0, Math.min(1, 1 - p.remaining / p.total)) : 0;
    return h('div', { className: 'rp-rest', role: 'timer', 'aria-label': 'Rest ' + clock(p.remaining) },
      h('div', { className: 'rp-rest-track' }, h('div', { className: 'rp-rest-fill', style: { width: (pct * 100) + '%' } })),
      h('div', { className: 'rp-rest-row' },
        h('div', { className: 'rp-rest-time' },
          h('span', { className: 'rp-rest-clock' }, clock(p.remaining)),
          p.total && h('span', { className: 'rp-rest-of' }, 'of ' + clock(p.total)),
          p.next && h('span', { className: 'rp-rest-next' }, p.next)),
        h('div', { className: 'rp-rest-actions' },
          p.onAdjust && h(Button, { variant: 'secondary', onClick: function () { p.onAdjust(-30); } }, '−30 s'),
          p.onAdjust && h(Button, { variant: 'secondary', onClick: function () { p.onAdjust(30); } }, '+30 s'),
          h(Button, { onClick: p.onStop }, p.stopLabel || 'Skip'))));
  }

  // WeightEntry — the readout plus "what you've used here" chips. Never blocks a typed weight.
  function WeightEntry(p) {
    var draft = React.useState(p.value === null || p.value === undefined ? '' : String(p.value)), text = draft[0], setText = draft[1];
    React.useEffect(function () { setText(p.value === null || p.value === undefined ? '' : String(p.value)); }, [p.value]);
    var id = React.useId();
    return h('div', { className: 'rp-we' },
      h('label', { htmlFor: id, className: 'rp-eyebrow' }, p.label || 'Weight'),
      h('div', { className: 'rp-we-readout' },
        h('input', { id: id, type: 'number', inputMode: 'decimal', value: text, disabled: p.readOnly, placeholder: '—',
          onInput: function (e) { setText(e.currentTarget.value); p.onChange && p.onChange(parseValue(e.currentTarget.value)); }, onChange: function () {},
          className: 'rp-we-input', style: { width: (Math.max(1, text.length) * 0.5 + 0.1) + 'em' } }),
        h('span', { className: 'rp-we-unit' }, p.unit || 'kg')),
      p.chips && p.chips.length > 0 && h('div', null,
        h('div', { className: 'rp-eyebrow', style: { marginBottom: 'var(--space-2)' } }, 'Used here'),
        h('div', { className: 'rp-chips' }, p.chips.map(function (c) {
          return h('button', { key: c.kg, type: 'button', disabled: p.readOnly, className: 'rp-chip rp-chip-' + String(c.state).toLowerCase(),
            'aria-pressed': c.state === 'CURRENT', onClick: function () { p.onChange && p.onChange(c.kg); } }, c.kg);
        }))),
      p.caption && h('p', { className: 'rp-caption' }, p.caption));
  }

  // PlateCalculator — the bar drawn side-on with one side's plates, plus the per-side breakdown.
  var PLATE_H = { '25': 100, '20': 100, '15': 88, '10': 74, '5': 56, '2.5': 44, '1.25': 36 };
  var PLATE_W = { '25': 18, '20': 16, '15': 14, '10': 12, '5': 10, '2.5': 8, '1.25': 7 };
  function PlateCalculator(p) {
    var side = (p.perSide || []).map(String);
    return h('div', { className: 'rp-pc' },
      h('div', { className: 'rp-pc-head' },
        h('div', null, h('div', { className: 'rp-eyebrow' }, 'Per side, ' + (p.barKg || 20) + ' kg bar'),
          h('div', { className: 'rp-pc-total' }, p.targetKg, h('span', { className: 'rp-set-u' }, 'kg'))),
        h('span', { className: 'rp-pc-side' }, side.reduce(function (a, m) { return a + Number(m); }, 0) + ' a side')),
      h('div', { className: 'rp-pc-bar', role: 'img', 'aria-label': side.length ? 'Each side: ' + side.join(', ') + ' kg' : 'Just the bar' },
        h('div', { className: 'rp-pc-steel' }),
        h('div', { className: 'rp-pc-collar' }),
        side.map(function (m, i) {
          return h('div', { key: i, 'data-mass': m, className: 'rp-pc-plate', style: { height: PLATE_H[m] + '%', width: PLATE_W[m] * 2 + 'px', background: 'var(--plate-' + m.replace('.', '\\.') + ')', color: DARK_LABEL[m] ? 'var(--plate-label-dark)' : 'var(--plate-label-light)' } }, h('span', null, m));
        })),
      p.remainderKg > 0 && h('p', { className: 'rp-field-error' }, p.remainderKg + ' kg short — no plate makes it up.'),
      p.tray && h('div', { className: 'rp-chips' }, p.tray.map(function (m) { return h(PlateChip, { key: m, mass: m }); })));
  }

  // RecordList — personal records, each a row linking to the session that set it.
  function RecordList(p) {
    if (!p.records || p.records.length === 0) return null;
    return h('section', { className: cx('rp-rec', p.dimmed && 'rp-rec-dim') },
      h('div', { className: 'rp-eyebrow' }, p.title || 'Records'),
      h('ul', { className: 'rp-rec-list' }, p.records.map(function (r, i) {
        return h('li', { key: i }, h('a', { href: r.href || '#', className: 'rp-rec-row' },
          h('span', null, h('span', { className: 'rp-rec-label' }, r.label), h('span', { className: 'rp-rec-meta' }, r.meta)),
          h('span', { className: 'rp-rec-value' }, r.value, r.unit && h('span', { className: 'rp-set-u' }, r.unit))));
      })));
  }

  // OfflineIndicator — the honest signal: the count of changes safe on this device.
  function OfflineIndicator(p) {
    if (p.pending === undefined || (p.online && p.pending === 0)) return null;
    return h('div', { className: cx('rp-status', !p.online && 'rp-status-off'), role: 'status' },
      !p.online && h(Icon, { name: 'offline', size: 16 }),
      h('span', null, h('strong', null, p.online ? 'Syncing' : 'Offline'), ' · ' + p.pending + ' change' + (p.pending === 1 ? '' : 's') + ' saved on this device'));
  }

  // NavBar — bottom tabs. Hidden during a live session (the rest timer owns the edge).
  var TABS = [{ id: 'train', label: 'Train' }, { id: 'history', label: 'History' }, { id: 'exercises', label: 'Exercises' }, { id: 'stats', label: 'Stats' }, { id: 'settings', label: 'Settings' }];
  function NavBar(p) {
    var items = p.items || TABS;
    return h('nav', { className: 'rp-nav' }, items.map(function (t) {
      var on = t.id === p.active;
      return h('a', { key: t.id, href: t.href || '#', className: cx('rp-tab', on && 'rp-tab-on'), 'aria-current': on ? 'page' : undefined,
        onClick: p.onSelect && function (e) { e.preventDefault(); p.onSelect(t.id); } },
        h(Icon, { name: t.icon || t.id }), h('span', null, t.label));
    }));
  }

  window.Reprise = Object.assign(window.Reprise || {}, {
    Button: Button, Panel: Panel, Field: Field, NumericField: NumericField,
    EmptyState: EmptyState, Skeleton: Skeleton, PlateChip: PlateChip, parseValue: parseValue,
    SetRow: SetRow, ExerciseCard: ExerciseCard, RestTimerBar: RestTimerBar, WeightEntry: WeightEntry, PlateCalculator: PlateCalculator,
    RecordList: RecordList, OfflineIndicator: OfflineIndicator, NavBar: NavBar, Icon: Icon
  });
})();
