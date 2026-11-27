/**
 * Splits a streamed assistant reply into separate chat messages: a paragraph break
 * (blank line) or an incoming tool call closes the current segment. Pure logic, no I/O.
 */

export class MessageSegmenter {
  private current = '';

  get currentText(): string {
    return this.current;
  }

  /**
   * Feed one streamed delta. Returns true when the accumulated buffer crossed a blank
   * line — the closed segment is everything up to the last blank line; `currentText`
   * continues with whatever followed it (possibly still empty).
   */
  feed(delta: string): boolean {
    this.current += delta;
    const boundary = this.current.lastIndexOf('\n\n');
    if (boundary >= 0) {
      this.current = this.current.slice(boundary + 2);
      return true;
    }
    return false;
  }

  /** A tool call starts: close the open segment (if any) and start fresh afterwards. */
  flush(): string {
    const closed = this.current;
    this.current = '';
    return closed;
  }
}
