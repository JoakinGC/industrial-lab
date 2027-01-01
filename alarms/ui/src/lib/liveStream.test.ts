import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { openLiveStream, type EventSourceLike, type LinkState } from './liveStream';

class FakeSource implements EventSourceLike {
  onmessage: EventSourceLike['onmessage'] = null;
  onerror: EventSourceLike['onerror'] = null;
  closed = false;
  close() {
    this.closed = true;
  }
  send(data: unknown) {
    this.onmessage?.({ data: JSON.stringify(data) });
  }
}

function open() {
  const sources: FakeSource[] = [];
  const states: LinkState[] = [];
  const data: unknown[] = [];
  const stop = openLiveStream<unknown>({
    url: '/api/stream',
    onState: (s) => states.push(s),
    onData: (d) => data.push(d),
    createSource: () => {
      const source = new FakeSource();
      sources.push(source);
      return source;
    },
  });
  const last = () => sources[sources.length - 1]!;
  return { sources, states, data, stop, last };
}

beforeEach(() => {
  vi.useFakeTimers();
});
afterEach(() => {
  vi.useRealTimers();
});

describe('openLiveStream', () => {
  it('is live after the first event and delivers it', () => {
    const stream = open();
    expect(stream.states).toEqual(['connecting']);
    stream.last().send({ n: 1 });
    expect(stream.states.at(-1)).toBe('live');
    expect(stream.data).toEqual([{ n: 1 }]);
  });

  it('reconnects after an error, waiting longer each time up to the limit', () => {
    const stream = open();
    for (const wait of [1000, 2000, 4000, 5000, 5000]) {
      const before = stream.sources.length;
      stream.last().onerror?.({});
      expect(stream.states.at(-1)).toBe('lost');
      expect(stream.last().closed).toBe(true);
      vi.advanceTimersByTime(wait - 1);
      expect(stream.sources).toHaveLength(before);
      vi.advanceTimersByTime(1);
      expect(stream.sources).toHaveLength(before + 1);
    }
  });

  it('starts the backoff again after receiving data', () => {
    const stream = open();
    stream.last().onerror?.({});
    vi.advanceTimersByTime(1000);
    stream.last().onerror?.({});
    vi.advanceTimersByTime(2000);
    stream.last().send({});
    expect(stream.states.at(-1)).toBe('live');
    stream.last().onerror?.({});
    vi.advanceTimersByTime(1000);
    expect(stream.sources).toHaveLength(4);
  });

  it('declares the data old when the server goes silent, and reopens', () => {
    const stream = open();
    stream.last().send({});
    vi.advanceTimersByTime(3000);
    stream.last().send({});
    vi.advanceTimersByTime(3499);
    expect(stream.states.at(-1)).toBe('live');
    vi.advanceTimersByTime(1);
    expect(stream.states.at(-1)).toBe('lost');
    vi.advanceTimersByTime(1000);
    expect(stream.sources).toHaveLength(2);
  });

  it('ignores an unreadable event without becoming live', () => {
    const stream = open();
    stream.last().onmessage?.({ data: '<html>' });
    expect(stream.states).toEqual(['connecting']);
    expect(stream.data).toEqual([]);
  });

  it('does nothing more once stopped', () => {
    const stream = open();
    stream.last().onerror?.({});
    stream.stop();
    vi.advanceTimersByTime(60_000);
    expect(stream.sources).toHaveLength(1);
    expect(stream.sources[0]!.closed).toBe(true);
  });
});
