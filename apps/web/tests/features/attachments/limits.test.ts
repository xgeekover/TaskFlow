import { describe, expect, it } from 'vitest';

import {
  attachmentLimitKeys,
  BYTES_PER_GB,
  BYTES_PER_MB,
  limitToInput,
  parseWholeNumber,
  preCheckUploads,
  projectAttachmentLimitsQuery,
  remainingQuotaBytes,
  unitToBytes,
  workspaceAttachmentLimitsQuery,
} from '@/features/attachments/limits';

import { attachmentLimits, MIB } from '../../support/fixtures';

/** The shared attachment-limit queries and the byte/MB/GB helpers (D-149, F1). */
describe('attachment limits — units', () => {
  it('counts 1 MB as 1 MiB and 1 GB as 1024 MB (the server\'s DataSize, OQ1)', () => {
    expect(BYTES_PER_MB).toBe(1_048_576);
    expect(BYTES_PER_GB).toBe(1_073_741_824);
    expect(unitToBytes(3, 'MB')).toBe(3_145_728);
    expect(unitToBytes(3, 'GB')).toBe(3_221_225_472);
    expect(unitToBytes(1024, 'MB')).toBe(unitToBytes(1, 'GB'));
  });

  it.each([
    [2_147_483_648, { value: '2', unit: 'GB' }],
    [1_572_864_000, { value: '1500', unit: 'MB' }],
    [1_048_576, { value: '1', unit: 'MB' }],
    [3 * BYTES_PER_GB + BYTES_PER_MB, { value: '3073', unit: 'MB' }],
  ] as const)('shows a stored %i bytes as %o (whole GB in GB, anything else in MB)', (bytes, shown) => {
    expect(limitToInput(bytes)).toEqual(shown);
  });

  it('shows a setting that is not there as an empty input in the fallback unit', () => {
    expect(limitToInput(null)).toEqual({ value: '', unit: 'MB' });
    expect(limitToInput(null, 'GB')).toEqual({ value: '', unit: 'GB' });
  });

  it.each([
    ['', null],
    ['   ', null],
    ['3', 3],
    [' 12 ', 12],
    ['007', 7],
    ['0', 0],
  ])('reads %j as %o', (text, value) => {
    expect(parseWholeNumber(text)).toBe(value);
  });

  it.each(['1.5', '-1', '1e3', '3 MB', '+2', '0x10', '１'])('reads %j as not a whole number (NaN)', (text) => {
    expect(parseWholeNumber(text)).toBeNaN();
  });

  it('never leaves less than nothing of the quota (it may have been lowered below the usage)', () => {
    expect(remainingQuotaBytes({ quotaBytes: 10 * MIB, usedBytes: 7 * MIB })).toBe(3 * MIB);
    expect(remainingQuotaBytes({ quotaBytes: 10 * MIB, usedBytes: 12 * MIB })).toBe(0);
  });
});

describe('attachment limits — the check before sending (F4, F5, OQ2)', () => {
  it('allows a file of exactly the per-file limit and refuses one byte more, naming the limit', () => {
    const limits = attachmentLimits({ maxFileSizeBytes: 5 * MIB });

    expect(preCheckUploads([5 * MIB, 5 * MIB + 1], limits)).toEqual([
      null,
      { kind: 'tooLarge', maxBytes: 5 * MIB },
    ]);
  });

  it('counts the quota over the files of one action, in order, and lets a later smaller file still fit', () => {
    const limits = attachmentLimits({ quotaBytes: 10 * MIB, usedBytes: 5 * MIB });

    expect(preCheckUploads([2 * MIB, 2 * MIB, 2 * MIB, MIB], limits)).toEqual([
      null,
      null,
      { kind: 'overQuota', remainingBytes: MIB },
      null,
    ]);
  });

  it('allows a file that fills the quota exactly', () => {
    expect(preCheckUploads([3 * MIB], attachmentLimits({ quotaBytes: 10 * MIB, usedBytes: 7 * MIB }))).toEqual([null]);
  });

  it('judges the per-file limit first and does not count a refused file against the quota', () => {
    const limits = attachmentLimits({ maxFileSizeBytes: 5 * MIB, quotaBytes: 8 * MIB, usedBytes: 0 });

    expect(preCheckUploads([6 * MIB, 4 * MIB, 4 * MIB], limits)).toEqual([
      { kind: 'tooLarge', maxBytes: 5 * MIB },
      null,
      null,
    ]);
  });

  it('sends everything when the limits could not be read: the server decides', () => {
    expect(preCheckUploads([1, 100 * MIB], null)).toEqual([null, null]);
  });
});

describe('attachment limits — queries', () => {
  it('keeps both endpoints under one key root of their own, apart per project and per workspace', () => {
    const project = projectAttachmentLimitsQuery('p-1');
    const workspace = workspaceAttachmentLimitsQuery('w-1');

    expect(project.queryKey.slice(0, 1)).toEqual([...attachmentLimitKeys.all]);
    expect(workspace.queryKey.slice(0, 1)).toEqual([...attachmentLimitKeys.all]);
    expect(project.queryKey).toEqual(attachmentLimitKeys.project('p-1'));
    expect(workspace.queryKey).toEqual(attachmentLimitKeys.workspace('w-1'));
    expect(project.queryKey).not.toEqual(attachmentLimitKeys.project('p-2'));
    // A project and a workspace with the same id are different values (the wiki ignores project overrides).
    expect(attachmentLimitKeys.project('x')).not.toEqual(attachmentLimitKeys.workspace('x'));
  });

  it('never serves a cached value as fresh: the server does not cache them either', () => {
    expect(projectAttachmentLimitsQuery('p-1').staleTime).toBe(0);
    expect(workspaceAttachmentLimitsQuery('w-1').staleTime).toBe(0);
  });
});
