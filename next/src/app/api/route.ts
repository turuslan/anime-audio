import { NextRequest } from "next/server";
import { api } from "@/api/server";

export async function POST(req: NextRequest) {
  const { name, args } = await req.json();
  console.info(`api ${JSON.stringify({ name, args })}`);
  return Response.json({
    result: await (api as any)[name].apply(api, args) ?? null,
  });
}
