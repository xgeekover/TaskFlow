/**
 * The Korean particle "(으)로" ("to …") depends on how the word before it ends: "'진행 중'으로" but "'완료'로" and
 * "'할 일'로" (a final ㄹ takes 로 too). Messages that name user data — a status the user named — pick the right form
 * from this, so a sentence never shows the "(으)로" crutch where it can be avoided.
 *
 * - `ro`: no final consonant, or ㄹ → 로
 * - `euro`: any other final consonant → 으로
 * - `either`: cannot be told from the text (Latin letters, symbols…) → (으)로
 */
export type DirectionalParticle = 'ro' | 'euro' | 'either';

const HANGUL_FIRST = 0xac00;
const HANGUL_LAST = 0xd7a3;
const FINALS = 28;
const FINAL_RIEUL = 8;

/** How each digit is read (영 일 이 삼 사 오 육 칠 팔 구) ends: 0·3·6 with a final consonant other than ㄹ. */
const DIGIT_PARTICLES: Record<string, DirectionalParticle> = {
  '0': 'euro',
  '1': 'ro',
  '2': 'ro',
  '3': 'euro',
  '4': 'ro',
  '5': 'ro',
  '6': 'euro',
  '7': 'ro',
  '8': 'ro',
  '9': 'ro',
};

/** Closing quotes, brackets and spaces after the word do not decide the particle; the last real character does. */
const TRAILING_PUNCTUATION = /[\s'"’”)\]}>.,!?…]+$/u;

export function directionalParticle(word: string): DirectionalParticle {
  const last = Array.from(word.replace(TRAILING_PUNCTUATION, '')).at(-1);
  if (last === undefined) {
    return 'either';
  }
  const code = last.codePointAt(0) ?? 0;
  if (code >= HANGUL_FIRST && code <= HANGUL_LAST) {
    const final = (code - HANGUL_FIRST) % FINALS;
    return final === 0 || final === FINAL_RIEUL ? 'ro' : 'euro';
  }
  return DIGIT_PARTICLES[last] ?? 'either';
}
