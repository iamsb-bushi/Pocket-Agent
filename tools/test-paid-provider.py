"""Offline V2 integration: a synthetic DeepSeek endpoint, never a real API request.

The policy, model definitions, and provider package mirror DeepSeekProvider.java;
only baseURL and the credential are replaced by loopback fixtures.  No user
credentials, conversations, or paid model calls are used.
"""
import argparse
import importlib.util
import json
import os
import pathlib
import secrets
import shutil
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = pathlib.Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('v2fixture', ROOT / 'tools/check-v2-tool-chain.py')
v2 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v2)

POLICY = [
    {'action': 'provider.use', 'resource': '*', 'effect': 'deny'},
    {'action': 'provider.use', 'resource': 'deepseek', 'effect': 'allow'},
    {'action': 'integration.use', 'resource': 'opencode', 'effect': 'deny'},
    {'action': 'websearch.use', 'resource': 'opencode', 'effect': 'deny'},
]

def model(name, vision):
    return {'name': name, 'capabilities': {'tools': True, 'input': ['text', 'image'] if vision else ['text'],
            'output': ['text'], 'reasoning': {'supported': True}, 'temperature': True},
            'limit': {'context': 1000000, 'output': 8192}}

class Handler(BaseHTTPRequestHandler):
    requests = []
    phone_requests = []
    def do_POST(self):
        size = int(self.headers.get('Content-Length', '0'))
        body = json.loads(self.rfile.read(size))
        if self.path == '/tool':
            self.phone_requests.append({'body':body,'token':self.headers.get('X-Phone-Use-Token')})
            if body.get('action')!='screen' or self.headers.get('X-Phone-Use-Token')!='fixture-phone-token':
                return v2.json_response(self,400,{'ok':False,'error':'unexpected fixture tool request'})
            return v2.json_response(self,200,{'ok':True,'screen':{'nodes':[{'text':'FIXTURE_PHONE_SCREEN'}]}})
        self.requests.append({'path': self.path, 'body': body,
                              'authorization': self.headers.get('Authorization')})
        number = len(self.requests)
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.end_headers()
        if number == 4:
            delta={'role':'assistant','reasoning_content':'fixture-reasoning','tool_calls':[{'index':0,
                'id':'call_fixture_phone','type':'function','function':{'name':'phone_get_screen','arguments':'{}'}}]}
        else:
            delta={'role':'assistant','content':'fixture-tool-complete' if number == 5 else 'fixture-streamed-text'}
        chunks = [
            {'id':'fake', 'object':'chat.completion.chunk', 'choices':[{'index':0, 'delta':delta, 'finish_reason':None}]},
            {'id':'fake', 'object':'chat.completion.chunk', 'choices':[{'index':0, 'delta':{}, 'finish_reason':
                'content_filter' if number == 3 else ('tool_calls' if number == 4 else 'stop')}]},
        ]
        for chunk in chunks:
            self.wfile.write(('data: '+json.dumps(chunk)+'\n\n').encode())
        self.wfile.write(b'data: [DONE]\n\n'); self.wfile.flush()
    def log_message(self, fmt, *args): pass

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--opencode', type=pathlib.Path, required=True)
    args=parser.parse_args()
    tempdir=ROOT / 'temporary'; tempdir.mkdir(exist_ok=True)
    folder=pathlib.Path(tempfile.mkdtemp(prefix='paid-fixture-', dir=tempdir))
    httpd=ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    process=None; lines=[]
    try:
        project, home=v2.prepare_project(ROOT, folder)
        policy_home=home / 'config/opencode'; policy_home.mkdir(parents=True, exist_ok=True)
        (policy_home / 'opencode.jsonc').write_text(json.dumps({'policies':POLICY}),encoding='utf-8')
        config={'model':'deepseek/deepseek-flash', 'providers':{'deepseek':{
            'name':'DeepSeek 官方 API（付费）', 'env':['DEEPSEEK_API_KEY'],
            'package':'@opencode/ai/providers/deepseek',
            'settings':{'baseURL':f'http://127.0.0.1:{httpd.server_port}'},
            'body':{'safety_check':{'level':'high'}},
            'models':{'deepseek-flash':model('DeepSeek Flash',True), 'deepseek-v4-pro':model('DeepSeek V4 Pro',False)}}},
            'policies':POLICY,'permission':{'*':'deny','phone_*':'allow'},'lsp':False,'formatter':False}
        (project / 'opencode.jsonc').write_text(json.dumps(config,ensure_ascii=False),encoding='utf-8')
        env=os.environ.copy()
        env.update({'HOME':str(home),'USERPROFILE':str(home),'XDG_DATA_HOME':str(home/'data'),
            'XDG_CONFIG_HOME':str(home/'config'),'XDG_CACHE_HOME':str(home/'cache'),
            'XDG_STATE_HOME':str(home/'state'),'TMPDIR':str(folder/'tmp'),
            'OPENCODE_DB':str(folder/'v2.db'),'OPENCODE_PASSWORD':secrets.token_hex(24),
            'OPENCODE_DISABLE_MODELS_FETCH':'1','OPENCODE_DISABLE_AUTOUPDATE':'1',
            'OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER':'1','OPENCODE_DISABLE_FFF':'1',
            'DEEPSEEK_API_KEY':'fixture-paid-key','PHONE_SKILL_NAMES':'[]','PHONE_STREAM_TOKEN':'fixture-stream-token',
            'PHONE_USE_ENABLED':'1','PHONE_USE_TOKEN':'fixture-phone-token',
            'PHONE_USE_URL':f'http://127.0.0.1:{httpd.server_port}/tool',
            'PHONE_WORKSPACE_ENABLED':'0','PHONE_SEARCH_ENABLED':'0',
            'PHONE_MEMORY_ENABLED':'0','PHONE_SKILLS_ENABLED':'0','PHONE_OCR_ENABLED':'0',
            'PHONE_WORKSPACE_DIR':str(project),'PWD':str(project),'NO_COLOR':'1',
            'HTTP_PROXY':'http://127.0.0.1:1','HTTPS_PROXY':'http://127.0.0.1:1',
            'http_proxy':'http://127.0.0.1:1','https_proxy':'http://127.0.0.1:1',
            'NO_PROXY':'127.0.0.1,localhost','no_proxy':'127.0.0.1,localhost'})
        for name in ('ALL_PROXY','all_proxy','OPENCODE_API_KEY','OPENAI_API_KEY','ANTHROPIC_API_KEY'):
            env.pop(name,None)
        process=subprocess.Popen([str(args.opencode),'serve','--hostname','127.0.0.1','--port','0','--stdio'],
            cwd=project,env=env,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
            text=True,encoding='utf-8',errors='replace')
        url=v2.wait_url(process,lines)
        models=v2.api_get(url,env['OPENCODE_PASSWORD'],project,'/api/model')
        config_snapshot=v2.api_get(url,env['OPENCODE_PASSWORD'],project,'/api/config')
        outputs=[]
        for chosen in ('deepseek/deepseek-flash','deepseek/deepseek-v4-pro','deepseek/deepseek-flash','opencode/big-pickle','deepseek/deepseek-flash'):
            r=subprocess.run([str(args.opencode),'run','--server',url,'--title','Fixture','--format','json',
                '--model',chosen,'--auto','--thinking'],cwd=project,env=env,input='Synthetic test only.',
                capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=90)
            outputs.append({'model':chosen,'exit':r.returncode,'stdout':r.stdout,'stderr':r.stderr})
        summary={'calls':len(Handler.requests),'paths':[x['path'] for x in Handler.requests],
            'models':[x['body'].get('model') for x in Handler.requests],
            'safety':[x['body'].get('safety_check') for x in Handler.requests],
            'auth_ok':all(x['authorization']=='Bearer fixture-paid-key' for x in Handler.requests),
            'run_exit':[x['exit'] for x in outputs],
            'normal_output':outputs[0]['stdout'][-2500:],
            'filtered_output':outputs[2]['stdout'][-2500:],
            'rejected_free_output':(outputs[3]['stdout']+outputs[3]['stderr'])[-1500:],
            'tool_output':outputs[4]['stdout'][-4000:], 'phone_requests':Handler.phone_requests,
            'server_tail':''.join(lines)[-6000:],
            'model_snapshot':models,'config_snapshot':config_snapshot}
        report=ROOT/'build/paid-provider-fixture.json'; report.parent.mkdir(exist_ok=True)
        report.write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
        print(json.dumps({k:summary[k] for k in ('calls','paths','models','safety','auth_ok','run_exit')},ensure_ascii=False),flush=True)
        assert len(Handler.requests)==5, 'expected five loopback requests and no free-provider request'
        assert summary['auth_ok'], 'fixture credential missing or altered'
        assert {m['providerID'] for m in models['data']} == {'deepseek'}, 'other providers present in native catalog'
        assert {m['id'] for m in models['data']} == {'deepseek-flash','deepseek-v4-pro'}, 'unexpected native model list'
        assert summary['models']==['deepseek-flash','deepseek-v4-pro','deepseek-flash','deepseek-flash','deepseek-flash'], 'wrong models'
        assert all(x['body'].get('safety_check')=={'level':'high'} for x in Handler.requests), 'safety_check missing'
        assert 'fixture-streamed-text' in outputs[0]['stdout'], 'no normal streamed response'
        assert 'provider.content-filter' in outputs[2]['stdout'], 'content filter error not propagated'
        assert outputs[3]['exit']!=0 or 'error' in outputs[3]['stdout'].lower(), 'free model not rejected'
        assert len(Handler.phone_requests)==1 and Handler.phone_requests[0]['body'].get('action')=='screen', 'phone tool not invoked once'
        assert 'FIXTURE_PHONE_SCREEN' in json.dumps(Handler.requests[4]['body']), 'phone tool result not sent to model'
        assert 'fixture-tool-complete' in outputs[4]['stdout'], 'tool round trip did not finish'
        print('PASS: provider policy, paid models, safety request body, streamed response, and simulated phone-tool round trip')
        print('Filter event evidence: '+str(report))
    finally:
        httpd.shutdown(); httpd.server_close()
        if process:
            try: process.stdin.close(); process.wait(timeout=10)
            except Exception: process.kill(); process.wait(timeout=10)
        if folder.resolve().parent == tempdir.resolve() and folder.name.startswith('paid-fixture-'):
            shutil.rmtree(folder,ignore_errors=True)

if __name__=='__main__': main()
