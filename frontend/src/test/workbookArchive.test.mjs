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

it('preserves workbook strings and numbers through the ZIP writer, unzipper and document reader', async () => {
  const stream = new PassThrough();
  const writer = new ExcelJS.stream.xlsx.WorkbookWriter({ stream, useSharedStrings: true });
  const sheet = writer.addWorksheet('Students');
  sheet.addRow(['AdmissionNo', 'Class']).commit();
  sheet.addRow(['A-14', 7]).commit();
  sheet.commit();
  await writer.commit();

  const chunks = [];
  for await (const chunk of stream) chunks.push(chunk);
  const bytes = Buffer.concat(chunks);
  const exceljs = createRequire(import.meta.url).resolve('exceljs');
  const unzipper = createRequire(exceljs)('unzipper');
  const { files } = await unzipper.Open.buffer(bytes);
  const sharedStrings = files.find((file) => file.path === 'xl/sharedStrings.xml');
  const worksheet = files.find((file) => file.path === 'xl/worksheets/sheet1.xml');
  expect(sharedStrings).toBeDefined();
  expect(worksheet).toBeDefined();
  const stringsXml = (await sharedStrings.buffer()).toString();
  for (const value of ['AdmissionNo', 'Class', 'A-14']) {
    expect(stringsXml).toContain(`<t>${value}</t>`);
  }
  const worksheetXml = (await worksheet.buffer()).toString();
  expect(worksheetXml).toContain('<c r="A2" t="s"><v>2</v></c>');
  expect(worksheetXml).toContain('<c r="B2"><v>7</v></c>');

  // BulkImportPanel uses this document API. ExcelJS 4's Node-only streaming
  // reader can miss trailing shared strings after unzipper's early end event.
  const reader = new ExcelJS.Workbook();
  await reader.xlsx.load(bytes);
  const rows = [];
  reader.worksheets[0].eachRow((row) => rows.push([row.getCell(1).value, row.getCell(2).value]));
  expect(rows).toEqual([['AdmissionNo', 'Class'], ['A-14', 7]]);
});
