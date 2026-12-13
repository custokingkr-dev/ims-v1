import { describe, expect, it } from 'vitest';
import { indiaInput, scheduleInstant } from './time';

describe('Telegram India-time schedules', () => {
  it('uses India time independently of the browser timezone', () => {
    expect(scheduleInstant('2026-12-15T09:30')).toBe('2026-12-15T04:00:00.000Z');
    expect(indiaInput('2026-12-15T04:00:00.000Z')).toBe('2026-12-15T09:30');
  });
  it.each(['', '2026-02-30T09:30', '2026-12-15T25:30', '15/12/2026 09:30', '2026-12-15T09:30Z'])('rejects invalid or ambiguous local input %s', value => {
    expect(() => scheduleInstant(value)).toThrow('Choose a valid date and time in India');
  });
});
