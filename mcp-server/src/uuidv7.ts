import { randomFillSync } from "node:crypto";

/**
 * RFC 9562 UUIDv7 — sortable, spec-stable across Kotlin plugin and this MCP.
 * Must produce identical on-the-wire shape as the Kotlin `UuidV7.generate()`.
 */
export function newUuidV7(): string {
  const buf = Buffer.alloc(16);
  randomFillSync(buf);

  const ms = BigInt(Date.now());
  buf[0] = Number((ms >> 40n) & 0xffn);
  buf[1] = Number((ms >> 32n) & 0xffn);
  buf[2] = Number((ms >> 24n) & 0xffn);
  buf[3] = Number((ms >> 16n) & 0xffn);
  buf[4] = Number((ms >> 8n) & 0xffn);
  buf[5] = Number(ms & 0xffn);
  // byte 6: version 7 in top 4 bits, keep random in bottom 4
  buf[6] = (buf[6] & 0x0f) | 0x70;
  // byte 8: RFC 4122 variant ("10") in top 2 bits
  buf[8] = (buf[8] & 0x3f) | 0x80;

  const hex = buf.toString("hex");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
}
