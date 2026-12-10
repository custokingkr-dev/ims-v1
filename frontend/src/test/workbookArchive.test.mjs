// @vitest-environment node
import { createRequire } from 'node:module';
import { PassThrough } from 'node:stream';
import { fileURLToPath } from 'node:url';
import ExcelJS from 'exceljs';
import { expect, it } from 'vitest';

it('expands and excludes filenames through both archive utilities used by ExcelJS', () => {
  const exceljs = createRequire(import.meta.url).resolve('exceljs');
  const archiver = createRequire(exceljs).resolve('archiver');
  const zipStream = createRequire(archiver).resolve('zip-stream');
  const cwd = fileURLToPath(new URL('../../', import.meta.url));

  for (const consumer of [archiver, zipStream]) {
    const { file } = createRequire(consumer)('archiver-utils');
    expect(file.expand({ cwd }, ['package*.json', '!package-lock.json'])).toEqual(['package.json']);
  }
});

it('streams an ExcelJS workbook through its ZIP writer and reader', async () => {
  const stream = new PassThrough();
  const writer = new ExcelJS.stream.xlsx.WorkbookWriter({ stream, useSharedStrings: true });
  const sheet = writer.addWorksheet('Students');
  sheet.addRow(['AdmissionNo', 'Class']).commit();
  sheet.addRow(['A-14', 7]).commit();
  sheet.commit();
  await writer.commit();

  const reader = new ExcelJS.stream.xlsx.WorkbookReader(stream, { sharedStrings: 'cache' });
  const rows = [];
  for await (const worksheet of reader) {
    for await (const row of worksheet) {
      rows.push([row.getCell(1).value, row.getCell(2).value]);
    }
  }
  expect(rows).toEqual([['AdmissionNo', 'Class'], ['A-14', 7]]);
});
