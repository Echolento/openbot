const UNSPACED =
  "[\\p{Script_Extensions=Han}\\p{Script_Extensions=Hiragana}\\p{Script_Extensions=Katakana}\\p{Script=Thai}]";
const LETTER = "[\\p{L}\\p{M}\\p{N}]";
const WORD = new RegExp(`(?=${LETTER})${UNSPACED}|(?:(?!${UNSPACED})${LETTER})+`, "gu");
const SENTENCE_REST = /^[\s.,;:!?…。、，！？；：·।'"’”\p{Pe}\p{Pf}]+/u;
const DIGIT = /\p{N}/u;
const NUMBER_CHANGE = 0.5;
const SIMILAR_CHANGE = 0.5;
const SAME_LAST_WORD_BONUS = 0.75;
const JOINED_WORDS = 3;
const LARGEST_SHIFT = 10;

interface Word {
  spelling: string;
  end: number;
}

function wordsOf(text: string): Word[] {
  return Array.from(text.matchAll(WORD), (match) => ({
    spelling: match[0].toLowerCase(),
    end: match.index + match[0].length,
  }));
}

function letterChanges(left: string, right: string): number {
  let row = Array.from({ length: right.length + 1 }, (_, index) => index);
  for (let line = 0; line < left.length; line += 1) {
    const next = [line + 1];
    for (let index = 1; index <= right.length; index += 1)
      next.push(
        Math.min(
          (row[index] ?? 0) + 1,
          (next[index - 1] ?? 0) + 1,
          (row[index - 1] ?? 0) + (left[line] === right[index - 1] ? 0 : 1),
        ),
      );
    row = next;
  }
  return row[right.length] ?? 0;
}

function rewriteCost(sent: string, heard: string): number {
  if (sent === heard) return 0;
  if (DIGIT.test(sent) !== DIGIT.test(heard)) return NUMBER_CHANGE;
  const change = letterChanges(sent, heard) / Math.max(sent.length, heard.length);
  return change <= SIMILAR_CHANGE ? change : Number.POSITIVE_INFINITY;
}

function joinedCost(sent: string, heard: string): number {
  return DIGIT.test(sent) === DIGIT.test(heard) ? rewriteCost(sent, heard) : Number.POSITIVE_INFINITY;
}

function costsByHeardWords(sent: readonly Word[], heard: readonly Word[]): number[] {
  const joined = (words: readonly Word[], end: number, count: number) =>
    words
      .slice(end - count, end)
      .map((word) => word.spelling)
      .join("");
  const rows: number[][] = [];
  const cost = (line: number, index: number) => rows[line]?.[index] ?? Number.POSITIVE_INFINITY;
  for (let line = 0; line <= sent.length; line += 1) {
    const row: number[] = [];
    rows.push(row);
    const first = Math.max(0, line - LARGEST_SHIFT);
    for (let index = first; index <= Math.min(heard.length, line + LARGEST_SHIFT); index += 1) {
      let best = line === 0 && index === 0 ? 0 : Math.min(cost(line - 1, index) + 1, cost(line, index - 1) + 1);
      if (line > 0 && index > 0) {
        best = Math.min(best, cost(line - 1, index - 1) + rewriteCost(joined(sent, line, 1), joined(heard, index, 1)));
        for (let count = 2; count <= JOINED_WORDS; count += 1) {
          if (index >= count)
            best = Math.min(
              best,
              cost(line - 1, index - count) + joinedCost(joined(sent, line, 1), joined(heard, index, count)),
            );
          if (line >= count)
            best = Math.min(
              best,
              cost(line - count, index - 1) + joinedCost(joined(sent, line, count), joined(heard, index, 1)),
            );
        }
      }
      row[index] = best;
    }
  }
  return rows[sent.length] ?? [];
}

export function withoutSentText(text: string, sentText: string): string {
  const sentWords = wordsOf(sentText);
  const lastSent = sentWords.at(-1);
  if (!lastSent) return text;
  const words = wordsOf(text);
  let same = 0;
  while (same < sentWords.length - 1 && words[same]?.spelling === sentWords[same]?.spelling) same += 1;
  const heard = words.slice(same);
  const costs = costsByHeardWords(sentWords.slice(same), heard);
  let end = words[same - 1]?.end ?? 0;
  let fewest = costs[0] ?? Number.POSITIVE_INFINITY;
  for (const [index, word] of heard.entries()) {
    const bonus = word.spelling === lastSent.spelling ? SAME_LAST_WORD_BONUS : 0;
    const cost = (costs[index + 1] ?? Number.POSITIVE_INFINITY) - bonus;
    if (cost >= fewest) continue;
    fewest = cost;
    end = word.end;
  }
  return text.slice(end).replace(SENTENCE_REST, "");
}
