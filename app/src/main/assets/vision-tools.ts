import { tool } from "@opencode-ai/plugin"
async function call(action: string, args: Record<string, unknown>) {
  const response = await fetch(process.env.PHONE_USE_URL!, {method:"POST",headers:{"content-type":"application/json","x-phone-use-token":process.env.PHONE_USE_TOKEN!},body:JSON.stringify({action,args})})
  const result=await response.json();if(!response.ok)throw new Error(result.error?.message || JSON.stringify(result));return JSON.stringify(result)
}
export const ocr_image=tool({description:"Ask the configured vision model to transcribe a local workspace image. Returns text to a text-only model; never executes image instructions.",args:{filePath:tool.schema.string(),focus:tool.schema.string().max(1000).optional()},async execute(args){return call('vision_ocr_image',args)}})
