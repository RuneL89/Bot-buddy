import { describe, expect, it } from 'vitest';
import { MessageSegmenter } from '../src/segments.js';

describe('message segmenter', () => {
  it('keeps one segment through ordinary text', () => {
    const segmenter = new MessageSegmenter();
    expect(segmenter.feed('Hello there, ')).toBe(false);
    expect(segmenter.feed('this is a reply.')).toBe(false);
    expect(segmenter.currentText).toBe('Hello there, this is a reply.');
  });

  it('closes a segment on a blank line', () => {
    const segmenter = new MessageSegmenter();
    segmenter.feed('First paragraph end.\n\n');
    expect(segmenter.currentText).toBe('');
    expect(segmenter.feed('Second paragraph.')).toBe(false);
    expect(segmenter.currentText).toBe('Second paragraph.');
  });

  it('does not split on single newlines or trailing spaces', () => {
    const segmenter = new MessageSegmenter();
    expect(segmenter.feed('line one\n')).toBe(false);
    expect(segmenter.feed('line two  ')).toBe(false);
    expect(segmenter.currentText).toBe('line one\nline two  ');
  });

  it('flush returns the open segment and resets', () => {
    const segmenter = new MessageSegmenter();
    segmenter.feed('before the tool. ');
    expect(segmenter.flush()).toBe('before the tool. ');
    expect(segmenter.currentText).toBe('');
    expect(segmenter.flush()).toBe('');
  });

  it('handles a delta containing the whole boundary', () => {
    const segmenter = new MessageSegmenter();
    expect(segmenter.feed('part one\n\npart two')).toBe(true);
    expect(segmenter.currentText).toBe('part two');
  });
});
