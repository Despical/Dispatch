import { describe, expect, it } from 'vitest';
import { flatten, mergeInto, parseLayout, reconcile, type Layout } from './account-groups';

describe('account groups layout', () => {
  it('appends accounts without a place and drops removed ones', () => {
    const layout: Layout = [{ kind: 'account', id: 1 }, { kind: 'group', id: 'g', name: 'Work', open: true, accounts: [2, 9] }];
    expect(flatten(reconcile(layout, [1, 2, 3]))).toEqual([1, 2, 3]);
    expect(reconcile(layout, [1, 3])).toEqual([{ kind: 'account', id: 1 }, { kind: 'account', id: 3 }]);
  });

  it('creates a group when one account is dropped onto another', () => {
    const result = mergeInto([{ kind: 'account', id: 1 }, { kind: 'account', id: 2 }, { kind: 'account', id: 3 }], 3, { account: 1 }, 'x');
    expect(result).toEqual([{ kind: 'group', id: 'x', name: 'New group', open: true, accounts: [1, 3] }, { kind: 'account', id: 2 }]);
  });

  it('moves an account out of its group into another group', () => {
    const layout: Layout = [
      { kind: 'group', id: 'a', name: 'A', open: false, accounts: [1, 2] },
      { kind: 'group', id: 'b', name: 'B', open: true, accounts: [3] }];
    const result = mergeInto(layout, 2, { group: 'b' });
    expect(result.map(item => item.kind === 'group' ? item.accounts : item.id)).toEqual([[1], [3, 2]]);
  });

  it('ignores malformed stored layouts', () => {
    expect(parseLayout('nope')).toEqual([]);
    expect(parseLayout('{"a":1}')).toEqual([]);
    expect(parseLayout(null)).toEqual([]);
  });
});
