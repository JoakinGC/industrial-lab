import type { Tag } from './types';

export const hasProblem = (tag: Tag) => tag.quality !== 'GOOD' || tag.error !== null;

const plain = (text: string) =>
  text.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLowerCase();

/** Every word of the query has to be somewhere in the names, the topic, the node or the unit. */
export function filterTags(tags: readonly Tag[], query: string, onlyProblems: boolean): Tag[] {
  const words = plain(query).split(/\s+/).filter(Boolean);
  return tags.filter((tag) => {
    if (onlyProblems && !hasProblem(tag)) return false;
    const text = plain(`${tag.label ?? ''} ${tag.tag} ${tag.topic} ${tag.nodeId} ${tag.unit ?? ''}`);
    return words.every((word) => text.includes(word));
  });
}
