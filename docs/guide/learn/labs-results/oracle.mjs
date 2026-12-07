import { readFileSync } from 'node:fs';
import { compareCell } from './runner/src/compare/compare.ts';
const cell = JSON.parse(readFileSync('contracts/policy-oracle.json', 'utf8')).cells.find(c => c.cellId === 'basic-expired');
const observed = {
  screen: { presence: { free: true, paid: false, video: false, download: false, advert: true }, notice: 'resubscribe' },
  server: { presence: { free: true, paid: true, video: false, download: false, advert: true }, notice: 'resubscribe' },
};
console.log(JSON.stringify({ before: compareCell(cell, observed), after: compareCell({ ...cell, expected: { ...cell.expected, paid: true } }, observed) }));
