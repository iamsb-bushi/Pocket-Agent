import {test} from 'node:test'
import assert from 'node:assert/strict'
import {createStreamHooks,observeModelFetch} from '../app/src/main/assets/native-stream-events.mjs'
test('native hooks forward actual per-part deltas with session/token, not a simulated typing timer',async()=>{
  process.env.PHONE_STREAM_TOKEN='fixture';const hooks=createStreamHooks();const write=process.stdout.write;const records=[]
  process.stdout.write=(s)=>{records.push(JSON.parse(s));return true}
  try{await hooks['chat.message']({sessionID:'ses_A'});await hooks.event({event:{type:'message.part.delta',properties:{sessionID:'ses_A',messageID:'m',partID:'p',field:'text',delta:'first'}}})
    assert.equal(records.length,1);assert.equal(records[0].token,'fixture');assert.equal(records[0].event.properties.delta,'first')
    await hooks.event({event:{type:'message.part.delta',properties:{sessionID:'ses_B',delta:'private'}}});assert.equal(records.length,1)
  }finally{process.stdout.write=write;delete process.env.PHONE_STREAM_TOKEN}
})
test('no streaming token or active prompt means no stdout event forwarding',async()=>{
  delete process.env.PHONE_STREAM_TOKEN;const hooks=createStreamHooks();let writes=0;const write=process.stdout.write;process.stdout.write=()=>{writes++;return true}
  try{await hooks['chat.message']({sessionID:'s'});await hooks.event({event:{type:'message.part.delta',properties:{sessionID:'s'}}});assert.equal(writes,0)}finally{process.stdout.write=write}
})
test('native session title updates use info.id and remain isolated from other sessions',async()=>{
  process.env.PHONE_STREAM_TOKEN='fixture';const hooks=createStreamHooks();const write=process.stdout.write;const records=[]
  process.stdout.write=(s)=>{records.push(JSON.parse(s));return true}
  try{
    await hooks['chat.message']({sessionID:'ses_A'})
    await hooks.event({event:{type:'session.updated',properties:{info:{id:'ses_A',title:'附件分析'}}}})
    assert.equal(records.length,1);assert.equal(records[0].event.properties.info.title,'附件分析')
    await hooks.event({event:{type:'session.updated',properties:{info:{id:'ses_B',title:'private'}}}})
    assert.equal(records.length,1)
  }finally{process.stdout.write=write;delete process.env.PHONE_STREAM_TOKEN}
})


test('HTTP lifecycle reports real resolved response, leaves request and response objects unchanged',async()=>{
  const records=[];const body={untouched:true};const result={ok:true,status:200};let observed
  const fetchImpl=async(input,init)=>{observed={input,init};return result}
  const fetch=observeModelFetch(fetchImpl,(...args)=>records.push(args),()=> 'ses_A')
  assert.equal(await fetch('https://api.deepseek.com/responses',{body}),result)
  assert.equal(observed.init.body,body);assert.deepEqual(records,[['ses_A','request_sending',undefined],['ses_A','response_headers',200]])
})
test('rejections are preserved and HTTP errors never claim success',async()=>{
  const records=[];const error=new Error('offline')
  const fetch=observeModelFetch(async()=>{throw error},(...args)=>records.push(args),()=> 's')
  await assert.rejects(fetch('https://api.deepseek.com/chat/completions'),e=>e===error)
  assert.deepEqual(records.map(r=>r[1]),['request_sending','request_error'])
  const failing=observeModelFetch(async()=>({ok:false,status:429}),(...args)=>records.push(args),()=> 's')
  await failing('https://api.deepseek.com/responses');assert.equal(records.at(-1)[1],'request_error');assert.equal(records.at(-1)[2],429)
})
test('catalog/search/other hosts and missing session are not labeled model requests',async()=>{
  let writes=0;const fetch=observeModelFetch(async()=>({ok:true,status:200}),()=>writes++,()=> 's')
  for(const u of ['https://api.deepseek.com/v1/models','https://example.com/responses','https://api.deepseek.com/v1/responses/extra'])await fetch(u)
  await observeModelFetch(async()=>({ok:true,status:200}),()=>writes++,()=> '')('https://api.deepseek.com/responses')
  assert.equal(writes,0)
})
test('request observer failure cannot break networking',async()=>{
  const result={ok:true,status:200};assert.equal(await observeModelFetch(async()=>result,()=>{throw Error('observer')},()=> 's')('https://api.deepseek.com/responses'),result)
})

test('current inference endpoints report lifecycle without altering the request or response',async()=>{
  for (const suffix of ['chat/completions','v1/chat/completions','responses']) {
    const records=[], input=new Request('https://api.deepseek.com/'+suffix), init={body:'unchanged'}
    const response={ok:false,status:403}
    const fetch=observeModelFetch(async(url,options)=>{
      assert.equal(url,input);assert.equal(options,init);return response
    },(...args)=>records.push(args),()=> 's')
    assert.equal(await fetch(input,init),response)
    assert.deepEqual(records,[['s','request_sending',undefined],['s','request_error',403]])
  }
})

test('new endpoint matching excludes other origins, paths, ports and plaintext',async()=>{
  let writes=0
  const fetch=observeModelFetch(async()=>({ok:true,status:200}),()=>writes++,()=> 's')
  for (const url of [
    'https://api.deepseek.com/v1/models',
    'https://api.deepseek.com/v1/chat/completions/extra',
    'https://api.deepseek.com.attacker.invalid/responses',
    'https://api.deepseek.com:444/responses',
    'http://api.deepseek.com/responses',
    'https://opencode.ai/inference/openai/v1/responses',
  ]) await fetch(url)
  assert.equal(writes,0)
})
