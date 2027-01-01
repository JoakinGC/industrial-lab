/**
 * What the operator is writing lives here, apart from the data of the server and from the rows
 * that show it: an update, a change of view or a closed form never loses it.
 */
export interface SilenceDraft {
  minutes: string;
  reason: string;
}

export interface Drafts {
  ack: Partial<Record<number, string>>;
  silence: Partial<Record<string, SilenceDraft>>;
}

export const NO_DRAFTS: Drafts = { ack: {}, silence: {} };
export const NEW_SILENCE: SilenceDraft = { minutes: '30', reason: '' };

export type DraftAction =
  | { type: 'ack'; id: number; comment: string }
  | { type: 'ack-sent'; id: number }
  | { type: 'silence'; ruleId: string; draft: SilenceDraft }
  | { type: 'silence-sent'; ruleId: string };

export function draftsReducer(drafts: Drafts, action: DraftAction): Drafts {
  switch (action.type) {
    case 'ack':
      return { ...drafts, ack: { ...drafts.ack, [action.id]: action.comment } };
    case 'ack-sent':
      return {
        ...drafts,
        ack: Object.fromEntries(Object.entries(drafts.ack).filter(([k]) => k !== String(action.id))),
      };
    case 'silence':
      return { ...drafts, silence: { ...drafts.silence, [action.ruleId]: action.draft } };
    case 'silence-sent':
      return {
        ...drafts,
        silence: Object.fromEntries(
          Object.entries(drafts.silence).filter(([k]) => k !== action.ruleId),
        ),
      };
  }
}
