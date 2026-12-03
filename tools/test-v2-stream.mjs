import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createV2StreamAdapter } from '../app/src/main/assets/native-stream-events.mjs'
import { nativeToolName, toolEnabled, guardCompactionTool } from '../app/src/main/assets/native-v2-plugin.mjs'

test('manual compaction denies any tool execution without changing normal tool policy', () => {
  assert.throws(() => guardCompactionTool({ PHONE_COMPACTION_ONLY: '1' }), /disabled/)
  assert.doesNotThrow(() => guardCompactionTool({}))
  assert.doesNotThrow(() => guardCompactionTool({ PHONE_COMPACTION_ONLY: '0' }))
})

test('V2 partial text, terminal snapshots and CLI IDs follow the fixed upstream contract', () => {
  const records=[], stream=createV2StreamAdapter('token', line=>records.push(JSON.parse(line)))
  stream.session('ses_A')
  const data={ sessionID:'ses_A',assistantMessageID:'msg_A',ordinal:0 }
  stream.event({id:'evt_start',type:'session.text.started',data})
  stream.event({id:'evt_delta',type:'session.text.delta',data:{...data,delta:'你'}})
  stream.event({id:'evt_end',type:'session.text.ended',created:100,data:{...data,text:'你好'}})
  const updates=records.map(x=>x.event)
  assert.equal(updates.find(x=>x.type==='message.part.delta').properties.delta,'你')
  const parts=updates.filter(x=>x.type==='message.part.updated').map(x=>x.properties.part)
  assert.equal(parts[0].id,'prt_start');assert.equal(parts.at(-1).id,'prt_start')
  assert.equal(parts.at(-1).text,'你好');assert.equal(parts.at(-1).time.end,100)
  assert(records.every(x=>x.token==='token' && x.sessionID==='ses_A'))
})

test('V2 tool lifecycle preserves names, actual arguments, text content and failures', () => {
  const records=[], stream=createV2StreamAdapter('token',s=>records.push(JSON.parse(s).event))
  stream.session('ses_A')
  const data={sessionID:'ses_A',assistantMessageID:'msg_A',id:'call_1'}
  stream.event({type:'session.tool.input.started',data:{...data,name:'phone_get_screen'}})
  stream.event({type:'session.tool.called',data:{...data,input:{depth:3}}})
  stream.event({type:'session.tool.success',data:{...data,content:[{type:'text',text:'real UI'}]}})
  const parts=records.filter(x=>x.type==='message.part.updated').map(x=>x.properties.part)
  assert.deepEqual(parts.map(x=>x.state.status),['pending','running','completed'])
  assert.equal(parts[2].state.output,'real UI');assert.deepEqual(parts[2].state.input,{depth:3})
  assert(parts.every(x=>x.id==='call_1' && x.tool==='phone_get_screen'))
  stream.event({type:'session.tool.failed',data:{...data,error:{message:'not found'}}})
  assert.equal(records.at(-1).properties.part.state.error,'not found')
})

test('V2 request stages, title and retry are real observations and exclude other sessions',()=>{
  const records=[], stream=createV2StreamAdapter('t',s=>records.push(JSON.parse(s)))
  stream.session('ses_A');stream.request('ses_B','request_sending');assert.equal(records.length,0)
  stream.request('ses_A','response_headers',200)
  assert.equal(records[0].event.properties.status,200)
  stream.event({type:'session.renamed',data:{sessionID:'ses_A',title:'标题'}})
  assert.equal(records.at(-1).event.properties.info.title,'标题')
  stream.event({type:'session.retry.scheduled',data:{sessionID:'ses_A',attempt:2}})
  assert.equal(records.at(-1).event.properties.status.attempt,2)
  const n=records.length
  stream.event({type:'session.text.delta',data:{sessionID:'ses_B',delta:'private'}})
  assert.equal(records.length,n)
  const off=createV2StreamAdapter('',()=>assert.fail('missing token'));off.session('ses_A');off.request('ses_A','request_sending')
})

test('V2 advertises only supported tools without exposing the removed API relay',()=>{
  const phone={phone:true}, work={workspace:true,phone:true,search:true}
  assert(!toolEnabled('caller_lookup',phone));assert(!toolEnabled('caller_lookup',work))
  assert(toolEnabled('phone_click',phone));assert(!toolEnabled('shell',phone))
  assert(toolEnabled('shell',work));assert(toolEnabled('network_download',work))
  assert(!toolEnabled('execute',work));assert(!toolEnabled('subagent',work));assert(!toolEnabled('opencode.session_remove',work))
  assert(!toolEnabled('memory_save',work));assert(toolEnabled('memory_save',{memory:true}))
  assert.equal(nativeToolName('shell'),'bash');assert.equal(nativeToolName('patch'),'apply_patch')
})
