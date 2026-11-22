export interface NativeEvidenceEvent {
  key: string;
  tag: string;
  notes: string;
  elapsedLabel: string;
}

/** Pending manifests have no final metadata seal; never render arbitrary JSON as React children. */
export function readableNativeEvents(value: unknown): { events: NativeEvidenceEvent[]; invalidCount: number } {
  if (!Array.isArray(value)) return { events: [], invalidCount: value == null ? 0 : 1 };
  const events: NativeEvidenceEvent[] = [];
  let invalidCount = 0;
  value.forEach((raw: unknown, index: number) => {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) { invalidCount++; return; }
    const event = raw as Record<string, unknown>;
    if (typeof event.bookmarkId !== 'string' || !event.bookmarkId.trim() || typeof event.tag !== 'string' ||
        typeof event.notes !== 'string' || typeof event.elapsedDurationMs !== 'number' ||
        !Number.isSafeInteger(event.elapsedDurationMs) || event.elapsedDurationMs < 0) {
      invalidCount++; return;
    }
    events.push({ key: `${event.bookmarkId}-${index}`, tag: event.tag || 'Bookmark', notes: event.notes,
      elapsedLabel: `+${Math.floor(event.elapsedDurationMs / 60000)}:${String(Math.floor(event.elapsedDurationMs / 1000) % 60).padStart(2, '0')}` });
  });
  return { events, invalidCount };
}
