/**
 * js-yaml 4 ships no type definitions. Only what the tests use is declared: `load` parses one YAML document into plain
 * values (the default schema), and the result is narrowed where it is used.
 */
declare module 'js-yaml' {
  export function load(source: string): unknown;
}
