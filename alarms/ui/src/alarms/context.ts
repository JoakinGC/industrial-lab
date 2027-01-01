import type { Dispatch } from 'react';
import type { DraftAction, Drafts } from './drafts';

/** What every view needs to act: who is at the keyboard, what is half written, and if it can. */
export interface Desk {
  operator: string;
  setOperator: (name: string) => void;
  drafts: Drafts;
  dispatch: Dispatch<DraftAction>;
  connected: boolean;
  /** Time of the server in the last state received. */
  now: string;
}
