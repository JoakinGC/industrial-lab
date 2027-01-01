import { describe, expect, it } from 'vitest';
import { draftsReducer, NO_DRAFTS } from './drafts';
import { arrange } from './order';
import { alarm } from './testData';

describe('drafts', () => {
  it('keeps each text until it is sent, whatever happens to the alarms', () => {
    let drafts = draftsReducer(NO_DRAFTS, { type: 'ack', id: 1, comment: 'voy' });
    drafts = draftsReducer(drafts, { type: 'ack', id: 2, comment: 'otra' });
    drafts = draftsReducer(drafts, {
      type: 'silence',
      ruleId: 'r',
      draft: { minutes: '15', reason: 'mantenimiento' },
    });
    // An update that closes and reorders alarms does not touch them.
    arrange(arrange([], [alarm(1), alarm(2)], false), [alarm(2)], true);
    expect(drafts.ack).toEqual({ 1: 'voy', 2: 'otra' });
    drafts = draftsReducer(drafts, { type: 'ack-sent', id: 1 });
    expect(drafts.ack).toEqual({ 2: 'otra' });
    expect(drafts.silence['r']?.reason).toBe('mantenimiento');
    expect(draftsReducer(drafts, { type: 'silence-sent', ruleId: 'r' }).silence).toEqual({});
  });
});
