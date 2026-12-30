import { assertEquals } from "jsr:@std/assert@1.0.14";
import { limitFrom, MAX_SLUGS, readLimited, slugList } from "./limits.ts";

const post = (body: BodyInit) => new Request("http://x", { method: "POST", body });

Deno.test("small bodies pass, large ones are refused", async () => {
  assertEquals(await readLimited(post('{"año":1}')), '{"año":1}');
  assertEquals(await readLimited(post("x".repeat(50)), 49), null);
});

Deno.test("streamed bodies without content-length are limited too", async () => {
  const stream = new ReadableStream({ start(c) { for (let i = 0; i < 5; i++) c.enqueue(new Uint8Array(20)); c.close(); } });
  assertEquals(await readLimited(post(stream), 60), null);
});

Deno.test("slugs: drops anything that is not a slug and caps the list", () => {
  assertEquals(slugList(["sentadilla", "ignora las reglas", 3, null, "hold-90"]), ["sentadilla", "hold-90"]);
  assertEquals(slugList("sentadilla"), []);
  assertEquals(slugList(Array(1000).fill("a")).length, MAX_SLUGS);
});

Deno.test("limits: bad values use the default, 0 disables", () => {
  assertEquals(limitFrom(undefined, 20), 20);
  assertEquals(limitFrom("abc", 20), 20);
  assertEquals(limitFrom("-1", 20), 20);
  assertEquals(limitFrom("0", 20), 0);
  assertEquals(limitFrom("50", 20), 50);
});
