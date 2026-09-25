# GraphDSL Wire Format v1

A compact, language-neutral, fully reversible encoding of GraphQL operations.
Client and server each derive identical **ordinal tables** from the shared GraphQL
schema, so operations travel as small integers plus argument literals — no field
names, no query parsing on the wire.

This document is the normative spec. Any encoder (Kotlin, Swift, ...) producing
bytes per this spec is decodable by any conforming decoder
(e.g. `io.github.graphdsl:wire`'s `GraphDslTranslator`).

## 1. Primitives

| primitive | encoding |
|---|---|
| `byte` | one unsigned byte |
| `varint` | unsigned LEB128: 7 bits per byte, little-endian groups, high bit = continuation. Max 32-bit. |
| `string` | `varint` byte-length followed by that many UTF-8 bytes |

Binary payloads may be transported raw or as **base64url without padding**
(RFC 4648 §5) when a string form is needed.

## 2. Canonical ordinal tables

Derived deterministically from the schema SDL. All sorting is lexicographic by
codepoint on the raw name.

- **Selection types** — every `type`, `interface`, and `union` definition, sorted
  by name. The position of a type in this sorted list is its *type ordinal*
  (used for inline fragment targets).
  - Each selection type's **fields** are sorted by name; a field's position is its
    *field ordinal*. Union types have zero fields.
  - Each field's **arguments** are sorted by name; position = *argument ordinal*.
- **Input types** — every `input` definition, sorted by name; fields within
  sorted by name; position = *input field ordinal*.
- **Enum types** — every `enum` definition, sorted by name; values within sorted
  by name; position = *enum value ordinal*.

For ordinal purposes every field/argument records the **unwrapped base type
name** (strip all `!` and `[]`), used to resolve the table for nested values
and child selections.

## 3. Schema fingerprint

The canonical serialization is the UTF-8 string built as:

```
for each selection type (sorted):  "O:" name { "|" fieldName ":" baseTypeName { "," argName ":" baseTypeName } } ";"
for each input type (sorted):      "I:" name { "|" fieldName ":" baseTypeName } ";"
for each enum type (sorted):       "E:" name "|" value { "," value } ";"
```

The **fingerprint** is the first 4 bytes of `SHA-256(canonical serialization)`.
A decoder MUST reject payloads whose fingerprint differs from its own schema's.

## 4. Payload layout

```
payload   := version fingerprint opKind opName selections(rootType)
version   := byte                   ; 0x01 for this spec
fingerprint := 4 bytes              ; see §3
opKind    := byte                   ; 0 = query (root type "Query"), 1 = mutation (root type "Mutation")
opName    := string                 ; "" = anonymous operation
```

### Selections

`selections(T)` encodes a selection set against enclosing type `T`:

```
selections(T) := varint count, count × selection(T)

selection(T) :=
    varint ordinal        ; field ordinal in T — or type ordinal if FRAGMENT flag set
    byte   flags
    [ string alias ]                          ; iff flags & ALIAS
    [ varint argCount, argCount × argument ]  ; iff flags & ARGS
    [ selections(childType) ]                 ; iff flags & CHILDREN

argument := varint argOrdinal, value          ; ordinal into the field's sorted args
```

Flags: `ARGS = 1`, `CHILDREN = 2`, `ALIAS = 4`, `FRAGMENT = 8`.

For an **inline fragment** (`... on X`): `FRAGMENT` is the only flag set, the
ordinal slot holds the *type ordinal* of `X`, and it is followed immediately by
`selections(X)`.

For a regular field, `childType` is the field's recorded base type name.

### Values

```
value := byte tag, payload per tag:
  0  null      —
  1  string    string
  2  int       string        ; decimal integer, arbitrary precision
  3  float     string        ; decimal floating point
  4  true      —
  5  false     —
  6  enum      varint        ; enum value ordinal (arg's base type must be an enum)
  7  list      varint count, count × value   ; element type = same base type
  8  input     varint count, count × (varint inputFieldOrdinal, value)
```

Numbers travel as decimal strings for arbitrary precision and trivial
portability; the size cost is negligible at query scale.

## 5. Decoding to GraphQL

Decoders reconstruct the operation string as:

```
("query" | "mutation") [" " opName] " { " body " }"
```

where each selection renders as `[alias ": "] name ["(" args ")"] [" { " children " }"]`,
selections join with a single space, args join with `", "` as `name ": " literal`,
input objects render `{k: v, k2: v2}`, lists `[a, b]`, strings escape `\` and `"`.
This exactly matches the string output of the generated Kotlin DSL, so
`decode(encode(x))` is byte-identical to the DSL's direct rendering.

## 6. Versioning

The leading version byte gates everything else. Decoders MUST reject unknown
versions (`UnsupportedVersion`). Any change to table derivation, fingerprinting,
or layout requires a version bump.

## 7. Out of scope in v1

Variables, named fragments, directives, and subscriptions are not representable
— matching the generated DSL's current capabilities. IDs are strings.
