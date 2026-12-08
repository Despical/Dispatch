import Sortable from 'sortablejs';
import { translate } from './preferences';

export type LayoutAccount = { kind: 'account'; id: number };
export type LayoutGroup = { kind: 'group'; id: string; name: string; open: boolean; accounts: number[] };
export type LayoutItem = LayoutAccount | LayoutGroup;
export type Layout = LayoutItem[];

export const DEFAULT_GROUP_NAME = 'New group';
const MAX_NAME = 40;

export function flatten(layout: Layout): number[] {
  return layout.flatMap(item => item.kind === 'account' ? [item.id] : item.accounts);
}

export function cleanName(name: string): string {
  return name.trim().replace(/\s+/g, ' ').slice(0, MAX_NAME) || DEFAULT_GROUP_NAME;
}

/** Parses a stored layout defensively; anything malformed is ignored. */
export function parseLayout(raw: string | null | undefined): Layout {
  if (!raw) return [];
  try {
    const data: unknown = JSON.parse(raw);
    if (!Array.isArray(data)) return [];
    const layout: Layout = [];
    for (const item of data as Array<Record<string, unknown>>) {
      if (item?.kind === 'account' && Number.isInteger(item.id)) layout.push({ kind: 'account', id: item.id as number });
      else if (item?.kind === 'group' && typeof item.id === 'string' && Array.isArray(item.accounts))
        layout.push({
          kind: 'group', id: item.id.slice(0, 64), name: cleanName(String(item.name ?? '')), open: item.open !== false,
          accounts: (item.accounts as unknown[]).filter((id): id is number => Number.isInteger(id))
        });
    }
    return layout;
  } catch { return []; }
}

/**
 * Keeps the layout in step with the real account list: unknown or duplicate ids are dropped, accounts without
 * a place are appended in server order, and a group never survives with fewer than one account.
 */
export function reconcile(layout: Layout, accountIds: number[]): Layout {
  const known = new Set(accountIds);
  const seen = new Set<number>();
  const result: Layout = [];
  for (const item of layout) {
    if (item.kind === 'account') {
      if (known.has(item.id) && !seen.has(item.id)) { seen.add(item.id); result.push(item); }
      continue;
    }
    const members = item.accounts.filter(id => known.has(id) && !seen.has(id));
    members.forEach(id => seen.add(id));
    if (members.length) result.push({ ...item, accounts: members });
  }
  for (const id of accountIds) if (!seen.has(id)) result.push({ kind: 'account', id });
  return result;
}

export function newGroupId(): string {
  return `g${Date.now().toString(36)}${Math.random().toString(36).slice(2, 8)}`;
}

/** Puts `moved` into a brand new group at the target's place, or into the target when it is already a group. */
export function mergeInto(layout: Layout, moved: number, target: { account: number } | { group: string }, id = newGroupId()): Layout {
  const stripped: Layout = layout
    .map(item => item.kind === 'group' ? { ...item, accounts: item.accounts.filter(a => a !== moved) } : item)
    .filter(item => !(item.kind === 'account' && item.id === moved));
  return stripped.map(item => {
    if ('account' in target && item.kind === 'account' && item.id === target.account)
      return { kind: 'group', id, name: DEFAULT_GROUP_NAME, open: true, accounts: [item.id, moved] } as LayoutGroup;
    if ('group' in target && item.kind === 'group' && item.id === target.group)
      return { ...item, open: true, accounts: [...item.accounts, moved] };
    return item;
  });
}

/** Rebuilds the layout from the rendered tree, which is what the user just rearranged. */
export function readLayout(list: HTMLElement, previous: Layout): Layout {
  const groups = new Map(previous.flatMap(item => item.kind === 'group' ? [[item.id, item] as const] : []));
  const layout: Layout = [];
  for (const child of Array.from(list.children) as HTMLElement[]) {
    if (child.dataset.account) layout.push({ kind: 'account', id: Number(child.dataset.account) });
    else if (child.dataset.group) {
      const known = groups.get(child.dataset.group);
      const accounts = Array.from(child.querySelectorAll<HTMLElement>(':scope > .account-group-body > [data-account]'))
        .map(row => Number(row.dataset.account));
      layout.push({ kind: 'group', id: child.dataset.group, name: known?.name ?? DEFAULT_GROUP_NAME, open: known?.open ?? true, accounts });
    }
  }
  return layout;
}

export type RenderOptions = {
  unread: (accountId: number) => number;
  onToggle: (group: LayoutGroup) => void;
  onRename: (group: LayoutGroup, name: string) => void;
};

const SVG = 'http://www.w3.org/2000/svg';
function svgIcon(path: string, className: string): SVGSVGElement {
  const svg = document.createElementNS(SVG, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24'); svg.setAttribute('aria-hidden', 'true'); svg.setAttribute('class', className);
  svg.setAttribute('fill', 'none'); svg.setAttribute('stroke', 'currentColor'); svg.setAttribute('stroke-width', '1.7');
  svg.setAttribute('stroke-linecap', 'round'); svg.setAttribute('stroke-linejoin', 'round');
  const p = document.createElementNS(SVG, 'path'); p.setAttribute('d', path); svg.append(p);
  return svg;
}

/** Slides a group open or closed in place; falls back to an instant switch without animation support. */
function showGroup(wrapper: HTMLElement, open: boolean): void {
  const body = wrapper.querySelector<HTMLElement>(':scope > .account-group-body')!;
  wrapper.classList.toggle('is-open', open);
  wrapper.querySelector('.account-group-toggle')?.setAttribute('aria-expanded', String(open));
  body.getAnimations?.().forEach(animation => animation.cancel());
  if (!body.animate || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) { body.hidden = !open; return; }
  body.hidden = false;
  body.style.overflow = 'hidden';
  const shut = { height: '0px', minHeight: '0px', marginTop: '0px', marginBottom: '0px', opacity: 0 };
  const wide = { height: `${body.offsetHeight}px`, opacity: 1 };
  const animation = body.animate(open ? [shut, wide] : [wide, shut],
    { duration: 200, easing: 'cubic-bezier(.2, .75, .25, 1)', fill: 'forwards' });
  animation.onfinish = () => { body.hidden = !open; body.style.overflow = ''; animation.cancel(); };
}

function groupElement(group: LayoutGroup, rows: Map<number, HTMLElement>, options: RenderOptions): HTMLElement {
  const wrapper = document.createElement('div');
  wrapper.className = `account-group${group.open ? ' is-open' : ''}`;
  wrapper.dataset.group = group.id;
  const head = document.createElement('div'); head.className = 'account-group-head';
  const toggle = document.createElement('button'); toggle.type = 'button'; toggle.className = 'nav-item account-group-toggle';
  toggle.setAttribute('aria-expanded', String(group.open));
  toggle.setAttribute('aria-keyshortcuts', 'Alt+ArrowUp Alt+ArrowDown');
  toggle.setAttribute('aria-describedby', 'account-order-help');
  const name = document.createElement('span'); name.className = 'account-group-name'; name.textContent = group.name;
  const unread = group.accounts.reduce((sum, id) => sum + options.unread(id), 0);
  const count = document.createElement('span'); count.className = 'nav-count'; count.textContent = unread ? String(unread) : '';
  toggle.append(
    svgIcon('M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z', 'nav-icon'), name, count);
  toggle.addEventListener('click', () => { options.onToggle(group); showGroup(wrapper, group.open); });
  const rename = document.createElement('button'); rename.type = 'button'; rename.className = 'account-group-rename';
  rename.setAttribute('aria-label', translate('Rename group')); rename.title = translate('Rename group');
  rename.append(svgIcon('M4 20h4l10.5-10.5a2.1 2.1 0 0 0-3-3L5 17zM13.5 7.5l3 3', 'nav-icon'));
  const startRename = () => {
    const input = document.createElement('input'); input.className = 'account-group-input'; input.value = group.name;
    input.maxLength = MAX_NAME; input.setAttribute('aria-label', translate('Group name'));
    let done = false;
    const finish = (commit: boolean) => {
      if (done) return; done = true;
      if (commit) options.onRename(group, input.value); else input.replaceWith(name);
    };
    input.addEventListener('keydown', event => {
      event.stopPropagation();
      if (event.key === 'Enter') finish(true); else if (event.key === 'Escape') finish(false);
    });
    input.addEventListener('blur', () => finish(true));
    input.addEventListener('click', event => event.stopPropagation());
    name.replaceWith(input); input.focus(); input.select();
  };
  rename.addEventListener('click', event => { event.stopPropagation(); startRename(); });
  name.addEventListener('dblclick', event => { event.preventDefault(); event.stopPropagation(); startRename(); });
  head.append(toggle, rename);
  const body = document.createElement('div'); body.className = 'account-group-body'; body.hidden = !group.open;
  for (const id of group.accounts) { const row = rows.get(id); if (row) body.append(row); }
  wrapper.append(head, body);
  return wrapper;
}

export function renderLayout(list: HTMLElement, layout: Layout, rows: Map<number, HTMLElement>, options: RenderOptions): void {
  list.replaceChildren(...layout.flatMap(item => {
    if (item.kind === 'account') { const row = rows.get(item.id); return row ? [row] : []; }
    return [groupElement(item, rows, options)];
  }));
}

export function confirmDialog(title: string, text: string, ok: string, cancel: string): Promise<boolean> {
  return new Promise(resolve => {
    const previous = document.activeElement as HTMLElement | null;
    const card = document.createElement('aside');
    card.className = 'external-link-confirm external-link-confirm-plain group-confirm';
    card.setAttribute('role', 'alertdialog'); card.setAttribute('aria-modal', 'true');
    const body = document.createElement('div');
    const heading = document.createElement('strong'); heading.textContent = title;
    const paragraph = document.createElement('p'); paragraph.textContent = text;
    const actions = document.createElement('div'); actions.className = 'group-confirm-actions';
    const no = document.createElement('button'); no.type = 'button'; no.textContent = cancel;
    const yes = document.createElement('button'); yes.type = 'button'; yes.textContent = ok; yes.className = 'danger';
    const close = (value: boolean) => {
      card.remove(); document.removeEventListener('keydown', onKey, true); previous?.focus?.({ preventScroll: true }); resolve(value);
    };
    const onKey = (event: KeyboardEvent) => { if (event.key === 'Escape') { event.stopPropagation(); close(false); } };
    no.addEventListener('click', () => close(false)); yes.addEventListener('click', () => close(true));
    document.addEventListener('keydown', onKey, true);
    actions.append(no, yes); body.append(heading, paragraph, actions); card.append(body);
    card.style.left = '50%'; card.style.top = '40%'; card.style.transform = 'translate(-50%, -50%)';
    document.body.append(card); no.focus();
  });
}

type SortOptions = {
  getLayout: () => Layout;
  /** Persists a new layout; rejects when saving fails. */
  save: (layout: Layout) => Promise<void>;
  onError: (error: unknown) => void;
  /** Re-renders the sidebar from the current (possibly restored) layout. */
  rerender: () => void;
  onSettled: () => void;
};

export function initAccountGroups(list: HTMLElement, status: HTMLElement, options: SortOptions) {
  const motion = window.matchMedia?.('(prefers-reduced-motion: reduce)');
  let dragging = false;
  let saving = false;
  let suppressClickUntil = 0;
  let mergeTarget: HTMLElement | null = null;
  const sortables: Sortable[] = [];
  const busy = () => dragging || saving;
  const topSelector = '.account-entry, .account-group';

  const setMergeTarget = (target: HTMLElement | null) => {
    if (target === mergeTarget) return;
    mergeTarget?.classList.remove('account-merge-target');
    mergeTarget = target;
    mergeTarget?.classList.add('account-merge-target');
  };

  const headRect = (item: HTMLElement) =>
    (item.querySelector(':scope > .account-group-head') ?? item).getBoundingClientRect();

  const pointerY = (event: Event): number | null => {
    const e = event as MouseEvent & TouchEvent;
    if (typeof e.clientY === 'number') return e.clientY;
    const touch = e.touches?.[0] ?? e.changedTouches?.[0];
    return touch ? touch.clientY : null;
  };

  // Sortable stops reporting once the pointer leaves every row, which must not leave a stale merge behind.
  const dropStaleTarget = (event: Event) => {
    if (!mergeTarget) return;
    const rect = headRect(mergeTarget), y = pointerY(event);
    if (y !== null && (y < rect.top || y > rect.bottom)) setMergeTarget(null);
  };

  async function commit(next: Layout, announce: string) {
    saving = true;
    sortables.forEach(s => s.option('disabled', true));
    list.setAttribute('aria-busy', 'true');
    try {
      await options.save(next);
      status.textContent = announce;
    } catch (error) {
      status.textContent = translate('Account layout could not be saved. Previous layout restored.');
      options.onError(error);
    } finally {
      saving = false;
      sortables.forEach(s => s.option('disabled', false));
      list.removeAttribute('aria-busy');
      options.onSettled();
      options.rerender();
    }
  }

  async function finishMove(moved: number | null, target: HTMLElement | null) {
    const previous = options.getLayout();
    let next = readLayout(list, previous);
    if (moved !== null && target) {
      const into = target.dataset.group ? { group: target.dataset.group } : { account: Number(target.dataset.account) };
      next = mergeInto(next, moved, into);
    }
    const emptied = next.filter((item): item is LayoutGroup => item.kind === 'group' && item.accounts.length === 0);
    if (emptied.length) {
      const name = previous.find(item => item.kind === 'group' && item.id === emptied[0].id) as LayoutGroup | undefined;
      const confirmed = await confirmDialog(
        translate('Remove this group?'),
        translate('"{0}" has no accounts left. Removing it does not delete any account.').replace('{0}', name?.name ?? emptied[0].name),
        translate('Remove group'), translate('Keep group'));
      if (!confirmed) { options.onSettled(); options.rerender(); return; }
      next = next.filter(item => item.kind === 'account' || item.accounts.length > 0);
    }
    const same = JSON.stringify(next) === JSON.stringify(previous);
    if (same) { options.onSettled(); options.rerender(); return; }
    await commit(next, translate('Account layout updated.'));
  }

  const common = {
    handle: '.account-head, .account-group-toggle',
    filter: '.account-sharing-indicator, .account-group-input',
    preventOnFilter: false,
    direction: 'vertical' as const,
    animation: motion?.matches ? 0 : 200,
    easing: 'cubic-bezier(.2, .75, .25, 1)',
    forceFallback: true,
    fallbackOnBody: true,
    fallbackTolerance: 6,
    delay: 180,
    delayOnTouchOnly: true,
    touchStartThreshold: 5,
    ghostClass: 'account-sort-placeholder',
    chosenClass: 'account-sort-chosen',
    fallbackClass: 'account-sort-floating',
    scrollSensitivity: 45,
    scrollSpeed: 8,
    onStart: () => { dragging = true; document.body.classList.add('sorting-accounts'); document.addEventListener('pointermove', dropStaleTarget); },
    onEnd: (event: Sortable.SortableEvent) => {
      dragging = false;
      document.removeEventListener('pointermove', dropStaleTarget);
      suppressClickUntil = performance.now() + 300;
      document.body.classList.remove('sorting-accounts');
      const target = mergeTarget; setMergeTarget(null);
      const dragged = event.item as HTMLElement;
      const moved = target && dragged.dataset.account ? Number(dragged.dataset.account) : null;
      void finishMove(moved, moved === null ? null : target);
    }
  };

  const topList = new Sortable(list, {
    ...common,
    draggable: topSelector,
    group: { name: 'accounts', pull: true, put: true },
    onMove: (event, original) => {
      const dragged = event.dragged as HTMLElement;
      const related = event.related as HTMLElement;
      const topLevel = related.parentElement === list && related.matches(topSelector);
      if (!topLevel || !dragged.classList.contains('account-entry') || related === dragged) { setMergeTarget(null); return; }
      const rect = headRect(related);
      const y = pointerY(original);
      if (y === null || y < rect.top || y > rect.bottom) { setMergeTarget(null); return; }
      // Rows only trade places once the pointer is almost past them; anywhere before that means "group these".
      // Letting Sortable swap on first contact would move the target away before it could be hovered.
      const down = Boolean(dragged.compareDocumentPosition(related) & Node.DOCUMENT_POSITION_FOLLOWING);
      const ratio = (y - rect.top) / rect.height;
      if (down ? ratio > .75 : ratio < .25) { setMergeTarget(null); return down ? 1 : -1; }
      setMergeTarget(related);
      return false;
    }
  });
  sortables.push(topList);
  const attachBodies = () => {
    sortables.slice(1).forEach(s => s.destroy()); sortables.length = 1;
    list.querySelectorAll<HTMLElement>('.account-group-body').forEach(bodyEl => sortables.push(new Sortable(bodyEl, {
      ...common,
      draggable: '.account-entry',
      // A group can never live inside another group.
      group: { name: 'accounts', pull: true, put: (_to, _from, dragEl) => dragEl.classList.contains('account-entry') },
      onMove: () => { setMergeTarget(null); return; }
    })));
  };
  attachBodies();
  const observer = new MutationObserver(() => { if (!dragging) attachBodies(); });
  observer.observe(list, { childList: true });

  const onClick = (event: MouseEvent) => {
    if (busy() || (event.detail > 0 && performance.now() < suppressClickUntil)) {
      event.preventDefault(); event.stopImmediatePropagation();
    }
  };
  const onKey = (event: KeyboardEvent) => {
    if (!event.altKey || !['ArrowUp', 'ArrowDown'].includes(event.key)) return;
    const item = (event.target as HTMLElement).closest<HTMLElement>('.account-entry, .account-group-head');
    if (!item) return;
    event.preventDefault(); event.stopPropagation();
    if (busy()) return;
    const unit = item.classList.contains('account-group-head') ? item.parentElement! : item;
    const sibling = (event.key === 'ArrowUp' ? unit.previousElementSibling : unit.nextElementSibling) as HTMLElement | null;
    if (!sibling) return;
    if (event.key === 'ArrowUp') unit.parentElement!.insertBefore(unit, sibling); else sibling.after(unit);
    void finishMove(null, null).then(() => undefined);
  };
  list.addEventListener('click', onClick, true); list.addEventListener('keydown', onKey);
  return {
    busy,
    destroy: () => {
      observer.disconnect(); sortables.forEach(s => s.destroy());
      list.removeEventListener('click', onClick, true); list.removeEventListener('keydown', onKey);
    }
  };
}
