import { UchError } from './types.js';

export type TextTransformOp =
  | 'strip_html'
  | 'normalize_whitespace'
  | 'normalize_line_endings'
  | 'deduplicate_lines'
  | 'lowercase'
  | 'uppercase'
  | 'titlecase'
  | 'find_replace';

export interface TextTransformResult {
  output: string;
  changed: boolean;
  inputBytes: number;
  outputBytes: number;
  lineDelta: number;
}

export function stripHtmlSafely(html: string): string {
  return html
    .replace(/<script[\s\S]*?<\/script>/gi, '')
    .replace(/<style[\s\S]*?<\/style>/gi, '')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<\/(p|div|li|tr|h[1-6])>/gi, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;/gi, "'");
}

export function transformText(
  input: string,
  op: TextTransformOp,
  params?: { find?: string; replace?: string; caseSensitive?: boolean }
): TextTransformResult {
  let out = input;
  switch (op) {
    case 'strip_html':
      out = stripHtmlSafely(input);
      break;
    case 'normalize_line_endings':
      out = input.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
      break;
    case 'normalize_whitespace':
      out = input
        .replace(/\r\n/g, '\n')
        .split('\n')
        .map((line) => line.replace(/[ \t]+/g, ' ').trim())
        .join('\n')
        .replace(/\n{3,}/g, '\n\n')
        .trim();
      break;
    case 'deduplicate_lines': {
      const seen = new Set<string>();
      const lines = input.replace(/\r\n/g, '\n').split('\n');
      out = lines
        .filter((line) => {
          if (seen.has(line)) return false;
          seen.add(line);
          return true;
        })
        .join('\n');
      break;
    }
    case 'lowercase':
      out = input.toLowerCase();
      break;
    case 'uppercase':
      out = input.toUpperCase();
      break;
    case 'titlecase':
      out = input.replace(/\b\w+/g, (w) => w.charAt(0).toUpperCase() + w.slice(1).toLowerCase());
      break;
    case 'find_replace': {
      const find = params?.find ?? '';
      if (!find) break;
      const flags = params?.caseSensitive ? 'g' : 'gi';
      const escaped = find.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      out = input.replace(new RegExp(escaped, flags), params?.replace ?? '');
      break;
    }
  }
  const encoder = new TextEncoder();
  const inLines = input ? input.split(/\r?\n/).length : 0;
  const outLines = out ? out.split(/\r?\n/).length : 0;
  return {
    output: out,
    changed: out !== input,
    inputBytes: encoder.encode(input).length,
    outputBytes: encoder.encode(out).length,
    lineDelta: outLines - inLines,
  };
}

/** Resolve {{placeholder}} templates safely; fails if any required placeholder is missing (LIB-18). */
export function resolveSnippetPlaceholders(
  template: string,
  values: Record<string, string>
): string {
  const placeholders = extractPlaceholders(template);
  const missing = placeholders.filter((name) => {
    const val = values[name];
    return val === undefined || val === '';
  });
  if (missing.length > 0) {
    throw new UchError(
      'PROCESSING_FAILED',
      `Missing required snippet values: ${missing.join(', ')}`,
      { statusCode: 422 }
    );
  }
  return template.replace(/\{\{\s*([a-zA-Z0-9_.-]+)\s*\}\}/g, (_, key: string) => values[key] ?? '');
}

export function extractPlaceholders(template: string): string[] {
  const found = new Set<string>();
  const re = /\{\{\s*([a-zA-Z0-9_.-]+)\s*\}\}/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(template)) !== null) {
    found.add(m[1]);
  }
  return Array.from(found);
}

export interface ParsedTable {
  headers: string[];
  rows: string[][];
  delimiter: ',' | '\t' | 'html';
  rowCount: number;
  columnCount: number;
}

function parseDelimitedLine(line: string, delimiter: string): string[] {
  const cells: string[] = [];
  let cur = '';
  let inQuotes = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (ch === '"') {
      if (inQuotes && line[i + 1] === '"') {
        cur += '"';
        i++;
      } else {
        inQuotes = !inQuotes;
      }
    } else if (ch === delimiter && !inQuotes) {
      cells.push(cur);
      cur = '';
    } else {
      cur += ch;
    }
  }
  cells.push(cur);
  return cells;
}

/** Parse TSV, CSV, or simple HTML <table> (TR-10). */
export function parseTableInput(raw: string): ParsedTable {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { headers: [], rows: [], delimiter: ',', rowCount: 0, columnCount: 0 };
  }

  if (/<table[\s>]/i.test(trimmed)) {
    const rowMatches = trimmed.match(/<tr[\s\S]*?<\/tr>/gi) ?? [];
    const parsedRows = rowMatches.map((tr) => {
      const cellMatches = tr.match(/<t[hd][\s\S]*?<\/t[hd]>/gi) ?? [];
      return cellMatches.map((cell) => stripHtmlSafely(cell).trim());
    });
    const [headers = [], ...rows] = parsedRows;
    return {
      headers,
      rows,
      delimiter: 'html',
      rowCount: rows.length,
      columnCount: headers.length,
    };
  }

  const lines = trimmed.replace(/\r\n/g, '\n').split('\n').filter((l) => l.length > 0);
  const firstLine = lines[0] ?? '';
  const tabCount = (firstLine.match(/\t/g) ?? []).length;
  const commaCount = (firstLine.match(/,/g) ?? []).length;
  const delimiter: ',' | '\t' = tabCount >= commaCount && tabCount > 0 ? '\t' : ',';

  const matrix = lines.map((l) => parseDelimitedLine(l, delimiter));
  const [headers = [], ...rows] = matrix;
  const columnCount = Math.max(headers.length, ...rows.map((r) => r.length));
  return {
    headers,
    rows,
    delimiter,
    rowCount: rows.length,
    columnCount,
  };
}

/** Neutralize spreadsheet formula injection (=, +, -, @, tab, CR) on untrusted export (TR-10). */
export function neutralizeFormulaCell(cell: string): string {
  if (/^[=+\-@\t\r]/.test(cell)) {
    return `'${cell}`;
  }
  return cell;
}

export function tableToCsv(
  table: ParsedTable,
  options?: { neutralizeFormulas?: boolean; delimiter?: ',' | '\t' }
): string {
  const neutralize = options?.neutralizeFormulas ?? true;
  const delim = options?.delimiter ?? ',';
  const escapeCell = (val: string) => {
    const safe = neutralize ? neutralizeFormulaCell(val) : val;
    if (safe.includes('"') || safe.includes(delim) || safe.includes('\n')) {
      return `"${safe.replace(/"/g, '""')}"`;
    }
    return safe;
  };
  const allRows = table.headers.length > 0 ? [table.headers, ...table.rows] : table.rows;
  return allRows.map((row) => row.map(escapeCell).join(delim)).join('\n');
}

export function tableToJson(table: ParsedTable): Array<Record<string, string>> {
  return table.rows.map((row) => {
    const obj: Record<string, string> = {};
    table.headers.forEach((h, idx) => {
      const key = h || `column_${idx + 1}`;
      obj[key] = row[idx] ?? '';
    });
    return obj;
  });
}
