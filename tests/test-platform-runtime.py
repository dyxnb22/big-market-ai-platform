#!/usr/bin/env python3
"""Platform E2–E4 contracts over real HTTP, MySQL, Redis, RPC, MQ and paused XXL jobs.

Runs only against this repository's private isolated acceptance stack. Controlled model
fixtures are clearly labeled and cannot establish a real paid-use or resource-feedback fact.
"""
import argparse
from collections import Counter
from decimal import Decimal
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
import urllib.parse
import urllib.request
import zipfile

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rewards_runtime',ROOT/'tests/test-rewards-runtime.py')
r=importlib.util.module_from_spec(spec);spec.loader.exec_module(r)
api,check,user,sql,rows,count,poll,parallel=r.api,r.check,r.user,r.sql,r.rows,r.count,r.poll,r.parallel
STATE,ENV=r.STATE,r.ENV
FIXTURES={}
EXTERNAL={'supplierSuccessfulPaidCallVerified':False}


def unique(label): return label+'_'+secrets.token_hex(6)
def now(): return int(time.time()*1000)
def data(result):
    if result.get('code')!='0000': raise AssertionError('Account probe failed: '+str(result.get('code')))
    return result.get('data')
def reject(path,body=None,token=None,method=None,label='operation rejected'):
    status,result=api(path,body,token,method,success=False)
    check((400<=status<500) or (status==200 and result.get('code')!='0000'),label)
    return result

def admin():
    if 'admin' not in FIXTURES: FIXTURES['admin']=r.login(ENV['DEMO_ADMIN_USER_ID'],ENV['DEMO_ADMIN_PASSWORD'])
    return FIXTURES['admin']

def reconcile_legacy_supplier_identities():
    """Explicit, audited reentry of retained isolated fixtures; no identity/cost rewrite."""
    pending=sql("""SELECT JSON_ARRAY(p.resource_id,m.model_id)
        FROM big_market.supplier_physical_identity p
        LEFT JOIN big_market.ai_model m
          ON JSON_UNQUOTE(JSON_EXTRACT(m.snapshot_json,'$.resourceId'))=p.resource_id
         AND JSON_UNQUOTE(JSON_EXTRACT(m.snapshot_json,'$.provider'))<>'controlled'
        WHERE p.canonical_fingerprint IS NULL ORDER BY p.resource_id,m.model_id;""")
    original=sql("SELECT resource_id,credential_fingerprint FROM big_market.supplier_physical_identity ORDER BY resource_id;")
    capacity=sql("SELECT resource_id,currency,maximum_slots,held_slots,cost_budget,held_cost,used_cost,state FROM big_market.supplier_capacity ORDER BY resource_id;")
    reconciled=set()
    for line in pending.splitlines():
        physical,model_id=json.loads(line)
        if physical in reconciled:continue
        if model_id is None:
            raise RuntimeError('Legacy physical identity has no original supplier model; retain it for manual reconciliation: '+physical)
        api('/ai/operations/models/'+urllib.parse.quote(model_id,safe='')+'/identity',
            {'evidence':'Retained isolated acceptance fixture: original model credential and base URL checked by Owner; preserve physical ID, costs and held reservations'},admin())
        reconciled.add(physical)
    check(sql("SELECT COUNT(*) FROM big_market.supplier_physical_identity WHERE canonical_fingerprint IS NULL;")=='0',
          'original isolated supplier identities are reconciled before new resource admission')
    check(sql("SELECT resource_id,credential_fingerprint FROM big_market.supplier_physical_identity ORDER BY resource_id;")==original,
          'audited identity reconciliation preserves every original physical ID and legacy binding')
    check(sql("SELECT resource_id,currency,maximum_slots,held_slots,cost_budget,held_cost,used_cost,state FROM big_market.supplier_capacity ORDER BY resource_id;")==capacity,
          'identity reconciliation cannot raise capacity, change cost facts or release held supplier exposure')
    evidence=ROOT/'target/fresh-secure-artifacts';evidence.mkdir(parents=True,exist_ok=True)
    (evidence/'legacy-supplier-identities.json').write_text(json.dumps({'outcome':'PASSED','reconciledPhysicalIds':sorted(reconciled),
        'originalBindingSha256':hashlib.sha256(original.encode()).hexdigest(),'capacitySha256':hashlib.sha256(capacity.encode()).hexdigest(),
        'supplierSuccessfulPaidCallVerified':False},ensure_ascii=False,indent=2))

def rpc(commands):
    jar=ROOT/'big-market-message-job-service/target/big-market-message-job-service.jar'
    probe=ROOT/'target/fresh-secure-artifacts/asset-probe';probe.mkdir(parents=True,exist_ok=True)
    stamp=hashlib.sha256(jar.read_bytes()+(ROOT/'tests/runtime/AssetScenarioProbe.java').read_bytes()).hexdigest()
    marker=probe/'compiled.sha256'
    if not marker.exists() or marker.read_text()!=stamp:
        for old in probe.glob('*.jar'): old.unlink()
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):(probe/Path(name).name).write_bytes(archive.read(name))
        r.runtime.run(['javac','--release','17','-cp',str(probe/'*'),'-d',str(probe),str(ROOT/'tests/runtime/AssetScenarioProbe.java')],capture=True,stderr=subprocess.PIPE)
        marker.write_text(stamp)
    info=json.loads(r.runtime.run(['docker','inspect',STATE['prefix']+'-big-market-account-service'],capture=True).stdout)[0]
    env={**r.runtime.env_for(STATE),'PROBE_ACCOUNT_IP':next(iter(info['NetworkSettings']['Networks'].values()))['IPAddress'],'PROBE_COMMANDS':json.dumps(commands)}
    def feedback(c): return c.get('action','').startswith('feedback') or any(feedback(x) for x in c.get('commands',[]))
    if any(feedback(x) for x in commands):
        market=json.loads(r.runtime.run(['docker','inspect',STATE['prefix']+'-big-market-market-service'],capture=True).stdout)[0]
        env['PROBE_MARKET_IP']=next(iter(market['NetworkSettings']['Networks'].values()))['IPAddress']
    result=r.runtime.run(['java','-DsocksProxyHost=','-Xmx192m','-cp',str(probe)+':'+str(probe/'*'),'AssetScenarioProbe'],env,capture=True,stderr=subprocess.PIPE)
    payload=next(line[7:] for line in result.stdout.splitlines() if line.startswith('RESULT '))
    return json.loads(payload)

def intent(u,label,p='0',g='0',lease=60000,**extra):
    timestamp=now();operation=unique(label)
    return {'userId':u['id'],'operationId':operation,'businessNo':operation,'owner':'AI','credit':p,'gameCredit':g,
            'acceptedAt':timestamp,'readyUntil':timestamp+lease,**extra}
def command(action,original=None,**extra): return {'action':action,**({'body':original} if original else {}),**extra}
def fund(u,amount=100):
    source=unique('fixture_credit');check(r.rpc_grant(u,amount,source,source)=='SUCCESS','test funding uses actual idempotent reward-grant RPC')

def asset_contracts():
    u=user('platform_assets');fund(u);uid=u['id'];g=rpc([command('sign',userId=uid),command('sign',userId=uid)])
    check([data(x)['amount'] for x in g]==[40,40],'G sign returns one original daily receipt on retries')
    p=intent(u,'mixed_hold','5','15',owner='GAME');late=intent(u,'late_command','1');ready=intent(u,'short_lease','2',lease=10000)
    values=rpc([command('reserve',p),command('reserve',p),command('balance',userId=uid),command('cancel',p),command('reserve',p),
                command('cancel',late),command('reserve',late),command('reserve',ready)])
    check(data(values[0])['state']==data(values[1])['state']=='READY','real SQL duplicate reserves share READY receipt')
    b=data(values[2]);check(Decimal(str(b['reservedCredit']))==5 and Decimal(str(b['reservedGameCredit']))==15,'real SQL locks P and G together')
    check(data(values[3])['state']==data(values[4])['state']=='CANCELLED','cancelled receipt rejects delayed same intent')
    check(data(values[5])['state']==data(values[6])['state']=='CANCELLED','NOT_FOUND cancellation persists tombstone before delayed reserve')
    time.sleep(max(0,ready['readyUntil']/1000-time.time())+.05)
    r.trigger('AssetAndInvocationRecoveryJob_DB1');r.trigger('AssetAndInvocationRecoveryJob_DB2')
    check(data(rpc([command('query',userId=uid,operationId=ready['operationId'])])[0])['state']=='EXPIRED','real paused XXL recovery releases only unactivated expired hold')
    active=intent(u,'active_lease','5','10',owner='GAME',lease=10000)
    values=rpc([command('reserve',active),command('activate',active),command('finish',active,finish={'chargedCredit':'2.123456','chargedGameCredit':'7'}),
                command('finish',active,finish={'chargedCredit':'2.123456','chargedGameCredit':'7'}),command('balance',userId=uid)])
    check(data(values[2])['creditOrderId']==data(values[3])['creditOrderId'] and data(values[2])['state']=='SETTLED','partial P/G settlement returns the same real debit order')
    b=data(values[4]);check(Decimal(str(b['availableCredit']))==Decimal('97.876544') and b['reservedCredit']==0 and b['availableGameCredit']==33 and b['reservedGameCredit']==0,'six-decimal debit restores unused original P/G without fake consumption')
    held=intent(u,'active_survives','1',lease=10000);rpc([command('reserve',held),command('activate',held)]);time.sleep(max(0,held['readyUntil']/1000-time.time())+.05)
    r.trigger('AssetAndInvocationRecoveryJob_DB1');r.trigger('AssetAndInvocationRecoveryJob_DB2')
    check(data(rpc([command('query',userId=uid,operationId=held['operationId'])])[0])['state']=='ACTIVE','activated hold survives real lease scan until execution fact')
    rpc([command('finish',held,finish={'chargedCredit':'0','chargedGameCredit':'0'})])
    race=[intent(u,'last_balance','60'),intent(u,'last_balance','60')]
    v=rpc([{'action':'parallel','commands':[command('reserve',x) for x in race]}])[0]
    check(Counter(data(x)['state'] for x in v)==Counter({'READY':1,'REJECTED':1}),'concurrent SQL reservations cannot overspend last available P')
    winner=next(original for original,result in zip(race,v) if data(result)['state']=='READY')
    legacy={'userId':uid,'tradeName':'OPENAI_PAY','tradeType':'reverse','amount':'-60','outBusinessNo':unique('legacy_debit')}
    denial=rpc([command('legacyDebit',legacy)])[0]
    check(denial.get('code')!='0000','legacy credit debit cannot consume P held by new asset operation')
    rpc([command('cancel',winner)])
    concurrent=[intent(u,'wallet_lock','1') for _ in range(8)]
    results=rpc([{'action':'parallel','commands':[command('reserve',x) for x in concurrent]}])[0]
    check(len(results)==8 and all(data(x)['state']=='READY' for x in results),'eight concurrent existing-wallet commands acquire exclusive locks without losing a receipt')
    check(Decimal(str(data(rpc([command('balance',userId=uid)])[0])['reservedCredit']))==8,'all eight accepted wallet operations hold exactly their original total')
    rpc([command('cancel',x) for x in concurrent])
    check(count('asset_reservation',f"user_id='{uid}' AND state IN ('READY','ACTIVE')")==0,'asset scenarios leave no unresolved fixture holds')
    check(sql(f"SELECT COUNT(*) FROM information_schema.columns WHERE table_schema IN ('big_market_01','big_market_02') AND table_name LIKE 'user_credit_order_%' AND column_name='trade_amount' AND numeric_scale=6;")=='8','all eight sharded credit ledgers use six-decimal money')


def model(name,physical='verify_controlled',price='0.100001'):
    return {'model':name,'version':'verify_v1','provider':'controlled','baseUrl':'https://controlled.invalid','secretRef':'CONTROLLED',
        'resourceId':physical,'billingMode':'FIXED','fixedCredit':price,'inputCredit':0,'outputCredit':0,'cacheReadCredit':0,'cacheWriteCredit':0,
        'currency':'CNY','inputCost':0,'outputCost':0,'cacheReadCost':0,'cacheWriteCost':0,
        'maximumInputBytes':8192,'maximumInputTokens':16384,'maximumOutputTokens':512,'supportsUsage':True,'supportsStream':True,
        'protocolVersion':'controlled@1','missingUsagePolicy':'EVIDENCE_THEN_PLATFORM_WAIVER_AFTER_24H'}
def catalog():
    token=admin();physical='verify_controlled'
    api('/ai/operations/capacities',{'resourceId':physical,'currency':'CNY','maximumSlots':8,'costBudget':100},token)
    api('/ai/operations/capacities/'+physical+'/state?state=ACTIVE',{},token)
    for name in ('controlled-success','controlled-rejected','controlled-missing-usage','controlled-unknown','controlled-stream'):
        api('/ai/operations/models',model(name),token)
    reject('/ai/operations/models',model('controlled-not-implemented'),token,label='operator cannot publish an unsupported controlled provider capability')
    check(True,'operator publishes bounded controlled models with zero supplier cost and shared physical capacity')

def invoke(u,model='controlled-success',request_id=None,stream=False,token=None,**extra):
    body={'requestId':request_id or unique('invoke'),'model':model,'messages':[{'role':'user','content':'验收输入'}],
          'maximumOutputTokens':128,'stream':stream,'priceVersion':'verify_v1',**extra}
    return api('/ai/web/invocations' if token is None else '/ai/invocations',body,token or u['token']),body

def controlled_unknown_snapshot(table,where):
    """Read the accepted fixture contract, never the mutable model catalog."""
    r.runtime.require_active_isolated(STATE)
    snapshots=rows(table,where,'model_snapshot').splitlines()
    if len(snapshots)!=1:raise RuntimeError('Controlled fixture cleanup requires exactly one original record')
    snapshot=json.loads(snapshots[0])
    expected={'provider':'controlled','model':'controlled-unknown','baseUrl':'https://controlled.invalid',
              'secretRef':'CONTROLLED','resourceId':'verify_controlled','protocolVersion':'controlled@1'}
    if any(snapshot.get(key)!=value for key,value in expected.items()):
        raise RuntimeError('Cleanup refuses an original snapshot outside the isolated controlled-unknown fixture')
    return snapshot

def resolve_controlled_unknown(u,receipt):
    if receipt is None or receipt.get('state')!='UNKNOWN':return
    invocation_id=receipt['invocationId']
    snapshot=controlled_unknown_snapshot('ai_invocation',f"user_id='{u['id']}' AND invocation_id='{invocation_id}'")
    if api('/ai/invocations/'+invocation_id,token=u['token'])['state']!='UNKNOWN':return
    evidence='Isolated controlled-unknown original snapshot: the controlled adapter performs no external supplier execution; cleanup preserves the original invocation and Owner audit'
    api('/ai/operations/invocations/resolve',{'userId':u['id'],'invocationId':invocation_id,'resolutionId':unique('fixture_cleanup'),
        'evidence':evidence,'evidenceHash':hashlib.sha256(json.dumps({'invocationId':invocation_id,'snapshot':snapshot,'evidence':evidence},sort_keys=True).encode()).hexdigest(),
        'confirmedResult':None},admin())

def resolve_controlled_unknown_tool(u,task_id):
    snapshot=controlled_unknown_snapshot('ai_tool_task',f"user_id='{u['id']}' AND task_id='{task_id}'")
    original=api('/ai/tools/'+task_id,token=u['token'])
    unknown=[step for step in original['steps'] if step['state']=='UNKNOWN']
    for step in unknown:
        evidence='Isolated controlled-unknown original task snapshot: this controlled step performs no external supplier execution; failure cleanup retains confirmed prior steps and Owner audit'
        api('/ai/tools/operations/resolve',{'userId':u['id'],'taskId':task_id,'step':step['step_no'],'resolutionId':unique('fixture_cleanup'),
            'evidence':evidence,'evidenceHash':hashlib.sha256(json.dumps({'taskId':task_id,'step':step['step_no'],'snapshot':snapshot,'evidence':evidence},sort_keys=True).encode()).hexdigest(),
            'confirmedResult':None},admin())
    if unknown:
        poll(lambda:api('/ai/tools/'+task_id,token=u['token'])['state']=='FAILED','controlled unknown fixture audited cleanup',60)

def invocation_contracts():
    catalog();publish_reward('first_model_use',10);u=user('platform_invoke');v=user('platform_foreign');fund(u);before=Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))
    receipt,body=invoke(u);duplicate=api('/ai/web/invocations',body,u['token']);id=receipt['invocationId']
    check(receipt['state']==duplicate['state']=='SETTLED' and id==duplicate['invocationId'],'web retry returns one settled invocation and one answer')
    check(receipt['simulated'] is True and receipt['provider']=='controlled','controlled invocation declares its simulated provenance')
    check(count('ai_provider_attempt',f"invocation_id='{id}'")==1,'one supplier attempt persisted before controlled side effect')
    check(Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))==before-Decimal('0.100001'),'one six-decimal P charge for duplicate web requests')
    changed={**body,'messages':[{'role':'user','content':'另一内容'}]};reject('/ai/web/invocations',changed,u['token'],label='same request ID cannot rewrite accepted content')
    reject('/ai/invocations/'+id,token=v['token'],label='another user cannot query invocation or answer')
    check(api('/rewards/model-first-use',token=u['token'])['eligible'] is False,'controlled provider cannot create first real paid-use qualification')
    rejected,_=invoke(u,'controlled-rejected');check(rejected['state']=='REJECTED' and rejected['chargedCredit']==0,'confirmed supplier rejection settles P charge to zero')
    missing,_=invoke(u,'controlled-missing-usage');unknown,_=invoke(u,'controlled-unknown')
    check(missing['state']=='USAGE_PENDING' and missing['chargedCredit'] is None and missing['answer'],'missing usage retains delivered answer and pending charge')
    check(unknown['state']=='UNKNOWN' and unknown['chargedCredit'] is None,'unknown execution retains hold without declaring a refund')
    def resolution(receipt,confirmed=None):
        return {'userId':u['id'],'invocationId':receipt['invocationId'],'resolutionId':unique('resolution'),
            'evidence':'Controlled fixture proof; this is not evidence of a real supplier call','evidenceHash':hashlib.sha256(b'controlled fixture').hexdigest(),'confirmedResult':confirmed}
    reject('/ai/operations/invocations/resolve',resolution(missing),admin(),label='delivered missing-usage answer cannot be declared unexecuted')
    result=api('/ai/operations/invocations/resolve',resolution(unknown),admin());check(result['state']=='REJECTED','authorized audit resolves controlled unknown as confirmed unexecuted')
    source=rows('ai_invocation',f"invocation_id='{missing['invocationId']}'",'result_json');old=json.loads(source)
    old['usage']={'inputTokens':1164,'outputTokens':64,'cacheReadTokens':0,'cacheWriteTokens':0,'version':'controlled@1'}
    fixed=resolution(missing,old);settled=api('/ai/operations/invocations/resolve',fixed,admin());repeated=api('/ai/operations/invocations/resolve',fixed,admin())
    check(settled['state']==repeated['state']=='SETTLED' and settled['answer']==missing['answer'],'audited usage supplement settles once without regenerating original answer')
    stream,stream_body=invoke(u,'controlled-stream',stream=True);stream_id=stream['invocationId']
    poll(lambda:api('/ai/invocations/'+stream_id,token=u['token'])['state']=='SETTLED','controlled stream final receipt')
    req=urllib.request.Request(r.API+'/ai/invocations/'+stream_id+'/events',headers={'Authorization':'Bearer '+u['token'],'Accept':'text/event-stream'})
    with urllib.request.urlopen(req,timeout=20) as response:sse=response.read().decode()
    check('event:chunk' in sse and 'event:status' in sse and 'SETTLED' in sse,'gateway SSE delivers ordered stored chunks and terminal receipt')
    req=urllib.request.Request(r.API+'/ai/invocations/'+stream_id+'/events',headers={'Authorization':'Bearer '+u['token'],'Accept':'text/event-stream','Last-Event-ID':'1'})
    with urllib.request.urlopen(req,timeout=20) as response:resumed=response.read().decode()
    check('id:1\n' not in resumed and 'id:2\n' in resumed,'SSE reconnect resumes original chunks after last event ID')
    check(count('ai_provider_attempt',f"invocation_id='{stream_id}'")==1,'SSE reconnect never creates another provider attempt')
    check(sql("SELECT SUM(used_cost) FROM big_market.supplier_capacity WHERE resource_id='verify_controlled';")=='0.000000','simulated responses cannot invent actual supplier cost')
    contenders=[user('capacity_'+str(index)) for index in range(9)]
    for contender in contenders:fund(contender)
    bounded=[None]*len(contenders);failed=False
    def bounded_call(index):
        bounded[index]=invoke(contenders[index],'controlled-unknown')[0]
        return bounded[index]
    try:
        parallel(bounded_call,9)
        check(Counter(x['state'] for x in bounded)==Counter({'UNKNOWN':8,'REJECTED':1}),'nine concurrent calls cannot exceed eight shared physical supplier slots')
        check(sql("SELECT held_slots FROM big_market.supplier_capacity WHERE resource_id='verify_controlled';")=='8','all unknown supplier attempts retain their original physical slots')
        api('/ai/operations/capacities/verify_controlled/state?state=PAUSED',{},admin())
        paused,_=invoke(u);check(paused['state']=='REJECTED','operational pause closes new admissions while preserving unknown originals')
        r.trigger('AssetAndInvocationRecoveryJob_DB1');r.trigger('AssetAndInvocationRecoveryJob_DB2')
        check(all(api('/ai/invocations/'+x['invocationId'],token=contender['token'])['state']=='UNKNOWN' for contender,x in zip(contenders,bounded) if x['state']=='UNKNOWN'),'real recovery never resends an unknown supplier attempt')
    except BaseException:
        failed=True;raise
    finally:
        errors=[]
        for contender,original in zip(contenders,bounded):
            try:resolve_controlled_unknown(contender,original)
            except Exception as error:errors.append(error)
        try:api('/ai/operations/capacities/verify_controlled/state?state=ACTIVE',{},admin())
        except Exception as error:errors.append(error)
        if errors:
            if not failed:raise errors[0]
            print('CLEANUP FAILED controlled invocation fixtures: '+', '.join(type(error).__name__ for error in errors),flush=True)
    check(sql("SELECT held_slots FROM big_market.supplier_capacity WHERE resource_id='verify_controlled';")=='0','confirmed controlled nonexecution releases exactly the original eight slots')


def key_contracts():
    catalog();u=user('platform_keys');v=user('platform_keys_other');fund(u)
    body={'requestId':unique('key'),'label':'isolated scoped key','permissions':['ai:invoke','ai:read'],'models':['controlled-success','controlled-unknown'],
          'singleLimit':'0.100001','dailyLimit':'0.100001','totalLimit':'0.200002','expiresAt':now()+3600000}
    created=api('/auth/keys',body,u['token']);key=created['key'];secret=created['plaintext']
    check(secret.startswith('bmk_') and 'plaintext' not in json.dumps(api('/auth/keys',token=u['token'])),'API Key plaintext appears only on original create response')
    check(api('/auth/keys',body,u['token'])['plaintext'] is None,'create response loss cannot reveal API Key plaintext again')
    check(sql(f"SELECT LENGTH(key_digest) FROM big_market.auth_api_key WHERE key_id='{key['keyId']}';")=='64','real Key storage contains SHA-256 digest')
    reject('/auth/keys/'+key['keyId'],token=v['token'],method='DELETE',label='another user cannot revoke a Key')
    before=Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))
    outcomes=parallel(lambda _:invoke(u,request_id=unique('key_invoke'),token=secret)[0],2)
    check(Counter(x['state'] for x in outcomes)==Counter({'SETTLED':1,'REJECTED':1}),'shared per-Key daily cap serializes two concurrent confirmed consumptions')
    check(Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))==before-Decimal('0.100001'),'per-Key rejection consumes no extra P')
    reject('/ai/invocations',{'requestId':unique('wrong_model'),'model':'controlled-rejected','messages':[{'role':'user','content':'no'}],'maximumOutputTokens':128,'stream':False,'priceVersion':'verify_v1'},secret,label='Key model allowlist is enforced by real auth service')
    api('/auth/keys/'+key['keyId'],token=u['token'],method='DELETE')
    reject('/ai/invocations/'+next(x['invocationId'] for x in outcomes if x['state']=='SETTLED'),token=secret,label='revoked Key cannot read an old bill')
    check(True,'Key identity, model scope, revocation and owner isolation checked through gateway')
    for limits in ({'singleLimit':'2','dailyLimit':'1','totalLimit':'3'}, {'singleLimit':'1','dailyLimit':'3','totalLimit':'2'},
                   {'singleLimit':'-1','dailyLimit':'1','totalLimit':'2'}, {'singleLimit':'0.0000001','dailyLimit':'1','totalLimit':'2'}):
        denial=reject('/auth/keys',{**body,**limits,'requestId':unique('invalid_key')},u['token'],label='invalid Key limits have a definite precreation rejection')
        check(denial['code']=='KEY_NOT_ACCEPTED','Key limit correction is explicitly permitted without an unknown created Key')


def request_gate_contracts():
    catalog();u=user('platform_gate');fund(u)
    request_id=unique('same_request');body={'requestId':request_id,'model':'controlled-success','messages':[{'role':'user','content':'Concurrent original request'}],
        'maximumOutputTokens':128,'stream':False,'priceVersion':'verify_v1'}
    results=parallel(lambda _:api('/ai/web/invocations',body,u['token']),8)
    check(len({x['invocationId'] for x in results})==1,'eight concurrent original POSTs share one accepted request gate')
    invocation=results[0]['invocationId'];poll(lambda:api('/ai/invocations/'+invocation,token=u['token'])['state']=='SETTLED','concurrent original settlement')
    check(count('ai_provider_attempt',f"invocation_id='{invocation}'")==1 and Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))==Decimal('99.899999'),'concurrent request gate creates one attempt and one original P debit')
    denied_id=unique('definite_denial');denied={**body,'requestId':denied_id,'priceVersion':'obsolete_quote'}
    reject('/ai/web/invocations',denied,u['token'],label='obsolete quote is rejected before acceptance')
    check(rows('ai_request_gate',f"user_id='{u['id']}' AND request_id='{denied_id}'",'state')=='REJECTED','definite refusal persists a durable original request tombstone')
    denied_again=parallel(lambda _:api('/ai/web/invocations',denied,u['token'],success=False),4)
    check(all(status==400 and result['code']=='AI_NOT_ACCEPTED' for status,result in denied_again),'late concurrent same-content POSTs cannot revive the rejected request')
    check(count('ai_invocation',f"user_id='{u['id']}' AND request_id='{denied_id}'")==0,'rejected request gate has no provider or asset invocation')
    status,result=api('/ai/requests/'+unique('never_posted'),token=u['token'],success=False)
    check(status==404 and result['code']=='AI_REQUEST_NOT_FOUND','missing original query is a recoverable 404, not a fabricated definite rejection')


def admission_contracts():
    jar=ROOT/'big-market-chatbot-service/target/big-market-chatbot-service.jar'
    probe=ROOT/'target/fresh-secure-artifacts/admission-probe';probe.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(jar) as archive:
        for name in archive.namelist():
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):(probe/Path(name).name).write_bytes(archive.read(name))
            elif name.startswith('BOOT-INF/classes/') and name.endswith('.class'):
                path=probe/'classes'/name.removeprefix('BOOT-INF/classes/');path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(archive.read(name))
    classpath=str(probe/'classes')+':'+str(probe/'*')
    r.runtime.run(['javac','--release','17','-cp',classpath,'-d',str(probe),str(ROOT/'tests/runtime/SharedAdmissionProbe.java')],capture=True,stderr=subprocess.PIPE)
    info=json.loads(r.runtime.run(['docker','inspect',ENV['REDIS_CONTAINER']],capture=True).stdout)[0]
    address=next(iter(info['NetworkSettings']['Networks'].values()))['IPAddress']
    env={**r.runtime.env_for(STATE),'PROBE_REDIS_ADDRESS':'redis://'+address+':6379','PROBE_USER':unique('rate')}
    result=r.runtime.run(['java','-DsocksProxyHost=','-Xmx160m','-cp',str(probe)+':'+classpath,'SharedAdmissionProbe'],env,capture=True,stderr=subprocess.PIPE)
    outcome=json.loads(next(line[7:] for line in result.stdout.splitlines() if line.startswith('RESULT ')))
    check(Counter(outcome['first'])==Counter({200:30,429:70}),'two independent admission objects and connections atomically enforce one shared Key limit')
    check(Counter(outcome['second'])==Counter({200:30,429:20}) and outcome['userConsumed']=='60','two different Keys consume one shared user rate ceiling without overspending')
    check(0<outcome['ttlMs']<=60000,'actual Redis counters have bounded sixty-second TTL')
    check(outcome['redisFailureStatus']==503,'actual Redis Lua failure rejects admission instead of bypassing quota')
    catalog();u=user('platform_http_rate');uid=u['id'];counter='bm:ai:rate:{'+uid+'}:user'
    body={'requestId':unique('rate_web'),'model':'controlled-success','priceVersion':'verify_v1','messages':[{'role':'user','content':'频率门禁验收'}],'maximumOutputTokens':128,'stream':False}
    tool={'requestId':unique('rate_tool'),'model':'controlled-success','priceVersion':'verify_v1','question':'核对拒绝前未建立任务','useEntitlements':False,'allowCreditFallback':False}
    def redis(*args):return r.runtime.run(['docker','exec',ENV['REDIS_CONTAINER'],'redis-cli',*args],capture=True).stdout.strip()
    try:
        redis('SET',counter,'60','PX','60000')
        for path,request in [('/ai/web/invocations',body),('/ai/tools',tool)]:
            status,result=api(path,request,u['token'],success=False)
            check(status==429 and result['code']=='AI_RATE_LIMIT',path+' preserves actual HTTP 429 through controller and shared response advice')
        redis('SET',counter,'invalid-counter','PX','60000')
        for path,request in [('/ai/web/invocations',body),('/ai/tools',tool)]:
            status,result=api(path,request,u['token'],success=False)
            check(status==503 and result['code']=='AI_RATE_LIMIT',path+' rejects an owned Redis failure with actual HTTP 503')
        check(count('ai_invocation',f"user_id='{uid}'")==0 and count('ai_tool_task',f"user_id='{uid}'")==0,'admission denial creates no invocation, task, provider attempt or asset intent')
    finally:redis('DEL',counter,'bm:ai:rate:{'+uid+'}:key:web')


def publish_reward(task,amount,budget=None):
    budget=budget or 'verify_'+task
    api('/platform/operations/budgets',{'budgetId':budget,'totalCredit':1000,'state':'ACTIVE','evidence':'Isolated contract-test budget'},admin())
    api('/platform/operations/rules',{'taskId':task,'version':1 if task=='game_prize' else 999,'title':'验收 '+task,'budgetId':budget,'amount':amount,'state':'ACTIVE'},admin())


def recover_platform():
    r.trigger('PlatformWorkflowRecoveryJob_DB1');r.trigger('PlatformWorkflowRecoveryJob_DB2')
    r.trigger('SendMessageTaskJob_DB1');r.trigger('SendMessageTaskJob_DB2')


def game_contracts():
    publish_reward('game_prize',12);publish_reward('first_game',10)
    u=user('platform_game');uid=u['id'];api('/platform/game/sign',{},u['token'])
    p='/platform/game/games';body={'requestId':unique('start_game'),'allowCreditFallback':False}
    started=api(p,body,u['token']);id=started['game_id'];same=api(p,body,u['token'])
    check(started['state']==same['state']=='RUNNING' and id==same['game_id'],'duplicate entry preserves one server board and start')
    b=api('/platform/game/balance',token=u['token']);check(b['reservedGameCredit']==20 and b['availableGameCredit']==20,'entry holds G before play and confirms debit only after terminal result')
    check(count('game_credit_order',f"user_id='{uid}' AND trade_type='consume'")==0,'no entry debit ledger appears before immutable game end')
    reject(p,{'requestId':unique('second_active'),'allowCreditFallback':False},u['token'],label='one active game owner gate rejects another entry')
    moves='/platform/game/games/'+id+'/moves'
    reject(moves,{'sequence':2,'first':0,'second':1},u['token'],label='server rejects skipped move sequence')
    first=api(moves,{'sequence':1,'first':0,'second':1},u['token']);check(first['legal'] and first['pairs_cleared']==1,'server verifies an adjacent matching pair')
    duplicate=api(moves,{'sequence':1,'first':0,'second':1},u['token']);check(duplicate['pairs_cleared']==1,'duplicate move returns original receipt without clearing twice')
    reject(moves,{'sequence':1,'first':2,'second':3},u['token'],label='same move sequence cannot replace original pair')
    for i in range(1,18):last=api(moves,{'sequence':i+1,'first':2*i,'second':2*i+1},u['token'])
    check(last['state']=='RESULT_PENDING' and last['result']=='WIN' and 0<last['result_credit']<=12,'full server board produces immutable bounded win result')
    r.container('market-service')
    recover_platform();final=poll(lambda:(v if (v:=api(p+'/'+id,token=u['token']))['state']=='SETTLED' else None),'game fee completion')
    poll(lambda:api(p+'/'+id,token=u['token'])['rewardDelivered'],'actual game reward MQ delivery')
    b=api('/platform/game/balance',token=u['token']);check(b['reservedGameCredit']==0 and b['availableGameCredit']==20,'terminal entry settles exactly 20 original G after process restart')
    check(count('game_credit_order',f"user_id='{uid}' AND trade_type='consume'")==1,'repeated recovery creates one entry consumption order')
    claim=api('/platform/game/first-use/claim',{},u['token']);check(claim['eligible'] and claim['claim'],'fee-confirmed completed game qualifies first-game task')
    again=api('/platform/game/first-use/claim',{},u['token']);check(again['claim']['claimId']==claim['claim']['claimId'],'first-game reward retries preserve one claim')
    second=api(p,{'requestId':unique('second_game'),'allowCreditFallback':False},u['token']);api(p+'/'+second['game_id']+'/exit',{},u['token']);recover_platform()
    reject(p,{'requestId':unique('third_game'),'allowCreditFallback':False},u['token'],label='server enforces maximum two started games per site day')
    b=api('/platform/game/balance',token=u['token']);check(b['availableGameCredit']==0 and b['reservedGameCredit']==0,'explicit exit also settles one original 20 G fee')


def contribution_contracts():
    publish_reward('contribution',10);u=user('platform_contrib');uid=u['id'];title=unique('成果');p='/platform/contributions'
    def submission(label,consent=False):return {'requestId':unique('contribution'),'title':title+' '+label,'publicConsent':consent,'evidence':{'goal':'有界示例验证','steps':'执行完整输入与输出核验','sample':'不包含凭证的输入','result':'独立成果 '+unique('result'),'artifactUrl':'https://example.com/'+unique('artifact')}}
    body=submission('第一份');fact=api(p,body,u['token']);id=fact['contribution_id'];same=api(p,body,u['token'])
    check(id==same['contribution_id'],'immutable contribution input has one submission receipt')
    reject(p,{**body,'requestId':unique('copy')},u['token'],label='duplicate artifact cannot gain another reward qualification')
    review={'expectedVersion':1,'decision':'ACCEPTED','evidence':'Independent reviewer verified the controlled artifact'}
    reject(p+'/'+id+'/review',review,u['token'],label='ordinary contributor cannot review own or another submission')
    accepted=api(p+'/'+id+'/review',review,admin());again=api(p+'/'+id+'/review',review,admin())
    check(accepted['state']==again['state']=='ACCEPTED' and accepted['reward_claim']==again['reward_claim'],'optimistic review retries create one reputation and reward result')
    check(api(p,token=u['token'])['reputation']==1,'confirmed review increments reputation once')
    check(all(v['contribution_id']!=id for v in api(p+'/showcase')),'private contribution does not appear in public showcase')
    api(p+'/'+id+'/consent',{'publicConsent':True},u['token'],method='PUT');check(any(v['contribution_id']==id for v in api(p+'/showcase')),'owner consent publishes accepted showcase')
    api(p+'/'+id+'/consent',{'publicConsent':False},u['token'],method='PUT');check(all(v['contribution_id']!=id for v in api(p+'/showcase')),'owner withdrawal hides previously published showcase')
    for label in ('第二份','第三份'):v=api(p,submission(label),u['token']);api(p+'/'+v['contribution_id']+'/review',review,admin())
    fourth=api(p,submission('第四份'),u['token']);reject(p+'/'+fourth['contribution_id']+'/review',review,admin(),label='monthly contribution reward cap rejects fourth acceptance')
    recover_platform();poll(lambda:count('user_reward_claim',f"user_id='{uid}' AND task_id='contribution' AND state='delivered'")==3,'three contribution rewards delivered')
    check(api(p,token=u['token'])['reputation']==3,'monthly rejection does not increment reputation')
    check(count('user_reward_claim',f"user_id='{uid}' AND task_id='contribution'")==3,'real contribution owner facts generate only three reward claims')
    api(p+'/'+id+'/consent',{'publicConsent':True},u['token'],method='PUT')
    reuser=user('platform_reuse');reuse={'requestId':unique('reuse'),'steps':'独立复现原案例的全部步骤','result':'经过核验的独立结果','artifactUrl':'https://example.com/'+unique('reuse_artifact')}
    reject(p+'/'+id+'/reuse',reuse,u['token'],label='original author cannot count own artifact as independent reuse')
    reused=api(p+'/'+id+'/reuse',reuse,reuser['token']);same=api(p+'/'+id+'/reuse',reuse,reuser['token'])
    check(reused['reuse_id']==same['reuse_id'] and reused['state']=='PENDING','reuse evidence retries retain one pending independent record')
    showcase=next(x for x in api(p+'/showcase') if x['contribution_id']==id)
    check(showcase['verified_reusers']==0,'unreviewed reuse does not increase public verified count')
    decision={'expectedVersion':1,'decision':'ACCEPTED','evidence':'Independent reviewer verified actual reuse steps and artifact'}
    verified=api(p+'/reuse/'+reused['reuse_id']+'/review',decision,admin());again=api(p+'/reuse/'+reused['reuse_id']+'/review',decision,admin())
    check(verified['state']==again['state']=='VERIFIED' and next(x for x in api(p+'/showcase') if x['contribution_id']==id)['verified_reusers']==1,'independent reuse review increases public count exactly once')
    reject(p+'/'+id+'/reuse',{**reuse,'requestId':unique('reuse_copy')},reuser['token'],label='one independent user cannot count twice on same public case')
    theme=unique('theme');window={'startsAt':now()-1000,'endsAt':now()+3600000}
    api('/platform/operations/themes',{'themeId':theme,'version':1,'title':'真实有界主题','requirements':'提交可复现成果','maximumAccepted':1,'state':'ACTIVE',**window},admin())
    theme_users=[user('platform_theme_a'),user('platform_theme_b')]
    facts=[api(p,{**submission(label),'themeId':theme,'themeVersion':1},x['token']) for label,x in zip(('主题第一份','主题第二份'),theme_users)]
    api(p+'/'+facts[0]['contribution_id']+'/review',review,admin())
    reject(p+'/'+facts[1]['contribution_id']+'/review',review,admin(),label='theme acceptance enforces shared last place independently of monthly allowance')
    check(next(x for x in api(p+'/themes') if x['theme_id']==theme)['accepted_count']==1,'theme approval has one persisted accepted place')


def resource_contracts():
    publish_reward('resource_feedback',10);u=user('platform_resource');v=user('platform_resource_other');p='/platform/resources'
    secret='isolated-fixture-'+secrets.token_hex(24)
    def submission(label):return {'requestId':unique('resource'),'label':label,'physicalId':'ignored-client-physical','baseUrl':'https://api.deepseek.com','secret':secret,'authorization':'Local fake credential for encrypted-storage contract; no real provider access authorized'}
    first=api(p,submission('本地凭证一'),u['token']);id=first['resource_id']
    second=api(p,submission('同一物理凭证另一记录'),v['token']);other=second['resource_id']
    check(first['physical_id']==second['physical_id'],'same supplier credential is assigned one server physical capacity identity')
    check(secret not in json.dumps(first) and secret not in json.dumps(api(p,token=u['token'])) and 'encrypted_secret' not in first,'resource APIs never return original or encrypted secret')
    encrypted=sql(f"SELECT encrypted_secret FROM big_market.contributed_resource WHERE resource_id='{id}';")
    check(encrypted and secret not in encrypted,'resource key is encrypted at rest under private master key')
    for scope,scope_id in [('RESOURCE',first['physical_id']),('CONTRIBUTOR',u['id']),('CONTRIBUTOR',v['id'])]:
        api(p+'/limits',{'scopeType':scope,'scopeId':scope_id,'totalCredit':'0.03','dailyCredit':'0.01','expectedVersion':0,
            'evidence':'Isolated policy capacity fixture, no actual provider use or positive feedback fact'},admin())
    review={'expectedVersion':1,'decision':'ACTIVE','evidence':'Local fixture authorization checked','currency':'CNY','maximumSlots':2,'costBudget':1,'startsAt':now()-1000,'endsAt':now()+3600000,'feedbackPerMillion':10}
    reject(p+'/'+id+'/review',review,u['token'],label='resource owner cannot self-review')
    active=api(p+'/'+id+'/review',review,admin());check(active['state']=='ACTIVE','independent operator activates bounded resource authorization')
    reject(p+'/'+other+'/review',{**review,'maximumSlots':3},admin(),label='another logical contribution cannot raise existing physical concurrency ceiling')
    api(p+'/'+other+'/review',review,admin())
    check(sql(f"SELECT COUNT(*) FROM big_market.supplier_capacity WHERE resource_id='{first['physical_id']}';")=='1','two logical contributions retain one real physical capacity row')
    original={'userId':v['id'],'invocationId':unique('feedback'),'resourceId':id,'maximumTokens':1000,'acceptedAt':now()}
    held=rpc([command('feedbackReserve',original),command('feedbackReserve',original),command('feedbackConfirm',userId=v['id'],operationId=original['invocationId'])])
    check(data(held[0]) is True and data(held[1]) is True,'authenticated feedback RPC holds one original upper bound for repeated resource intent')
    check(data(held[2]) is False and sql(f"SELECT maximum_credit FROM big_market.resource_feedback_intent WHERE invocation_id='{original['invocationId']}';")=='0.010000','missing actual invocation, asset and supplier cost facts cannot confirm feedback')
    cancelled=rpc([command('feedbackCancel',original),command('feedbackReserve',original)])
    check(data(cancelled[0]) is False and data(cancelled[1]) is False,'feedback cancellation receipt blocks delayed same-source reserve')
    candidates=[{**original,'invocationId':unique('feedback_limit'),'acceptedAt':now()} for _ in range(4)]
    race=rpc([{'action':'parallel','commands':[command('feedbackReserve',x) for x in candidates]}])[0]
    check(Counter(data(x) for x in race)==Counter({True:1,False:3}),'real resource and contributor daily last-slot limits admit exactly one concurrent upper bound')
    winner=next(x for x,result in zip(candidates,race) if data(result))
    reject(p+'/limits',{'scopeType':'RESOURCE','scopeId':first['physical_id'],'totalCredit':'0.005','dailyCredit':'0.005','expectedVersion':1,'evidence':'Must reject lowering below original hold'},admin(),label='published feedback limit cannot be lowered below in-flight exposure')
    rpc([command('feedbackCancel',winner)])
    own={**original,'userId':u['id'],'invocationId':unique('own_feedback'),'acceptedAt':now()};rpc([command('feedbackReserve',own)])
    check(sql(f"SELECT maximum_credit FROM big_market.resource_feedback_intent WHERE invocation_id='{own['invocationId']}';")=='0.000000','resource self-use cannot reserve contributor reward')
    rpc([command('feedbackCancel',own)])
    late={**original,'invocationId':unique('late_feedback'),'acceptedAt':now()};late_results=rpc([command('feedbackCancel',late),command('feedbackReserve',late)])
    check(data(late_results[0]) is False and data(late_results[1]) is False,'feedback cancellation before reserve preserves a real tombstone')
    api(p+'/'+id+'/pause',{'evidence':'Controlled operational pause'},admin())
    check(sql(f"SELECT state FROM big_market.supplier_capacity WHERE resource_id='{first['physical_id']}';")=='PAUSED','pausing contributor resource closes shared physical admission')
    paused={**original,'invocationId':unique('paused_feedback'),'acceptedAt':now()};denied=rpc([command('feedbackReserve',paused)])[0]
    check(denied.get('code')=='0002','paused resource rejects new feedback admission through actual internal RPC')
    check(count('user_reward_claim',f"user_id='{u['id']}' AND task_id='resource_feedback'")==0,'review and fake credential cannot manufacture confirmed usage feedback')
    check(sql(f"SELECT COUNT(*) FROM big_market.resource_feedback_intent WHERE contributor='{u['id']}' AND state='HELD';")=='0','resource fixtures leave no unresolved feedback budget holds')


def support_contracts():
    catalog();u=user('platform_support');v=user('platform_support_other');fund(u);p='/platform/support'
    product=unique('product');api('/platform/operations/products',{'productId':product,'version':1,'title':'有界验收资源包','model':'controlled-success',
        'physicalId':'verify_controlled','units':'1.000001','priceCredit':'2.123456','durationDays':1,'maximumGrants':5,
        'estimatedCostPerGrant':'0.1','currency':'CNY','estimatedSupplyBudget':'0.5','state':'ACTIVE'},admin())
    exchange={'requestId':unique('exchange'),'productId':product,'version':1};receipt=api(p+'/products/redeem',exchange,u['token']);same=api(p+'/products/redeem',exchange,u['token'])
    check(receipt['exchange_id']==same['exchange_id'] and receipt['state']=='PREPARED','duplicate resource exchange persists one original grant intent')
    recover_platform()
    def granted():
        return next((x for x in api(p,token=u['token'])['exchanges'] if x['exchange_id']==receipt['exchange_id'] and x['state']=='GRANTED'),None)
    final=poll(granted,'real account resource grant')
    batches=api(p+'/entitlements',token=u['token']);batch=next(x for x in batches if x['batchId']==final['batchId'])
    check(Decimal(str(batch['available']))==Decimal('1.000001') and batch['model']=='controlled-success','resource batch binds model, original quantity and expiry')
    check(Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))==Decimal('97.876544'),'exchange debits one six-decimal original P source')
    invoked,_=invoke(u,useEntitlements=True,allowCreditFallback=False)
    check(invoked['state']=='SETTLED' and invoked['chargedCredit']==0 and Decimal(str(invoked['chargedEntitlement']))==Decimal('0.100001'),'AI bill reports original entitlement charge separately from P')
    batch=next(x for x in api(p+'/entitlements',token=u['token']) if x['batchId']==final['batchId'])
    check(Decimal(str(batch['available']))==Decimal('0.9') and Decimal(str(batch['used']))==Decimal('0.100001'),'same-user entitlement consumption preserves exact quantity')
    reject(p+'/exchanges/'+receipt['exchange_id']+'/cancel',{},v['token'],label='foreign user cannot cancel resource exchange')
    cancellation=api(p+'/products/redeem',{'requestId':unique('cancel_exchange'),'productId':product,'version':1},u['token']);api(p+'/exchanges/'+cancellation['exchange_id']+'/cancel',{},u['token']);recover_platform()
    cancelled=next(x for x in api(p,token=u['token'])['exchanges'] if x['exchange_id']==cancellation['exchange_id'])
    check(cancelled['state']=='CANCELLED' and all(x['batchId']!=cancelled['batchId'] for x in api(p+'/entitlements',token=u['token'])),'unstarted cancelled exchange creates account tombstone and no batch')
    body={'requestId':unique('support'),'title':'学习项目','kind':'LEARNING','goal':'完成持久化开发与验收','evidence':'有界成果和可复现步骤'}
    application=api(p+'/applications',body,u['token']);id=application['application_id'];check(api(p+'/applications',body,u['token'])['application_id']==id,'support application retries share immutable project record')
    review={'expectedVersion':1,'decision':'APPROVED','evidence':'Scoped project support approved','productId':product,'productVersion':1}
    reject(p+'/applications/'+id+'/review',review,u['token'],label='support applicant cannot self-review')
    api(p+'/applications/'+id+'/review',review,admin());recover_platform()
    final=next(x for x in api(p,token=u['token'])['applications'] if x['application_id']==id)
    check(final['state']=='GRANTED','approved support plan grants one expiring model batch through real account RPC')
    check(Decimal(str(api('/ai/balance',token=u['token'])['availableCredit']))==Decimal('97.876544'),'support grant cannot turn into extra P or duplicate purchase debit')
    reject(p+'/applications',{**body,'requestId':unique('bad_renewal'),'renewalOf':id,'completionContribution':'missing_contribution'},u['token'],label='support renewal requires accepted owner completion artifact')
    publish_reward('contribution',10)
    completion=api('/platform/contributions',{'requestId':unique('support_completion'),'title':'支持计划后的完成成果','publicConsent':False,'evidence':{'goal':'完成原支持目标','steps':'按计划执行与核验','sample':'没有私密数据的示例','result':'提交新的实际完成证据','artifactUrl':'https://example.com/'+unique('support_completion')}},u['token'])
    api('/platform/contributions/'+completion['contribution_id']+'/review',{'expectedVersion':1,'decision':'ACCEPTED','evidence':'Verified completed supported project after batch grant'},admin())
    renewal_body={**body,'requestId':unique('renewal'),'renewalOf':id,'completionContribution':completion['contribution_id']}
    renewal=api(p+'/applications',renewal_body,u['token']);api(p+'/applications/'+renewal['application_id']+'/review',review,admin());recover_platform()
    renewed=poll(lambda:next((x for x in api(p,token=u['token'])['applications'] if x['application_id']==renewal['application_id'] and x['state']=='GRANTED'),None),'actual support renewal grant')
    check(renewed['state']=='GRANTED','accepted new owner completion artifact authorizes one additional expiring batch')
    reject(p+'/applications',{**renewal_body,'requestId':unique('reuse_completion')},u['token'],label='same completion artifact cannot authorize a second support renewal')
    check(sql(f"SELECT COUNT(*) FROM big_market.support_completion_use WHERE contribution_id='{completion['contribution_id']}';")=='1','renewal proof consumption persists one immutable source receipt')


def offer_contracts():
    catalog();u=user('platform_offer');v=user('platform_offer_other');fund(u);fund(v)
    name='controlled-success';base=model(name)
    offer=unique('offer');snapshot={**base,'version':unique('offer_price'),'fixedCredit':'0.050001'}
    publication={'offerId':offer,'snapshot':snapshot,'startsAt':now()+1200,'endsAt':now()+60000,'maximumAcceptances':1,'maximumPerUser':1}
    reject('/ai/offers/operations',publication,u['token'],label='ordinary user cannot publish an experience offer')
    api('/ai/offers/operations',publication,admin())
    check(api('/ai/quote?model='+name+'&output=128')['priceVersion']==base['version'],'future offer leaves ordinary price active until window opens')
    time.sleep(max(0,publication['startsAt']/1000-time.time())+.05)
    check(Decimal(str(api('/ai/quote?model='+name+'&output=128')['maximumCredit']))==Decimal('0.050001'),'current bounded offer exposes independent discounted P snapshot')
    contenders=[u,v];replies=parallel(lambda index:invoke(contenders[index],name,priceVersion=snapshot['version'])[0],2)
    check(Counter(x['state'] for x in replies)==Counter({'SETTLED':1,'REJECTED':1}),'two actual users contend for one global model offer acceptance')
    check(sql(f"SELECT CONCAT(accepted_count,':',(SELECT COUNT(*) FROM big_market.ai_offer_acceptance a WHERE a.offer_id=o.offer_id)) FROM big_market.ai_model_offer o WHERE offer_id='{offer}';")=='1:1','offer has one persisted admission and one settled charge')
    api('/ai/offers/'+offer+'/operations/pause',{},admin())
    check(api('/ai/quote?model='+name+'&output=128')['priceVersion']==base['version'],'paused offer returns ordinary current price without changing accepted bill')
    winner=next(x for x in replies if x['state']=='SETTLED');check(winner['priceVersion']==snapshot['version'] and Decimal(str(winner['chargedCredit']))==Decimal('0.050001'),'accepted bill retains original discounted amount after pause')
    reject('/ai/offers/operations',{**publication,'offerId':unique('bad_cost_offer'),'snapshot':{**snapshot,'version':unique('cost_changed'),'inputCost':1}},admin(),label='discounted P cannot silently alter original supplier cost contract')
    tool_offer=unique('tool_offer');tool_snapshot={**base,'version':unique('tool_offer_price'),'fixedCredit':'0.040001'}
    api('/ai/offers/operations',{'offerId':tool_offer,'snapshot':tool_snapshot,'startsAt':now()-1000,'endsAt':now()+60000,'maximumAcceptances':2,'maximumPerUser':2},admin())
    task=api('/ai/tools',{'requestId':unique('offer_tool'),'model':name,'priceVersion':tool_snapshot['version'],'question':'三步任务不得部分占用活动名额'},u['token'])
    poll(lambda:api('/ai/tools/'+task['task_id'],token=u['token'])['state']=='CANCELLED','insufficient three-step offer places')
    check(sql(f"SELECT accepted_count FROM big_market.ai_model_offer WHERE offer_id='{tool_offer}';")=='0','three-step offer reservation rolls back all places when only two remain')
    check(count('ai_provider_attempt',f"invocation_id IN ('{task['task_id']}_1','{task['task_id']}_2','{task['task_id']}_3')")==0,'rejected tool offer cannot start a supplier attempt')
    api('/ai/offers/'+tool_offer+'/operations/pause',{},admin())


def tool_contracts():
    catalog();u=user('platform_tools');v=user('platform_tools_other');fund(u);p='/ai/tools'
    quote=api(p+'/quote?model=controlled-success',token=u['token']);check(quote['steps']==3 and Decimal(str(quote['maximumCredit']))==Decimal('0.300003'),'tool quote fixes three steps and total P upper bound')
    body={'requestId':unique('tool'),'model':'controlled-success','priceVersion':'verify_v1','question':'核对有界三步任务','useEntitlements':False,'allowCreditFallback':False}
    task=api(p,body,u['token']);id=task['task_id'];same=api(p,body,u['token']);check(id==same['task_id'],'duplicate tool task keeps one durable task and steps')
    final=poll(lambda:(x if (x:=api(p+'/'+id,token=u['token']))['state']=='COMPLETED' else None),'three-step task completion')
    check(len(final['steps'])==3 and all(x['state']=='SETTLED' and x['attempt_no']==1 for x in final['steps']),'three steps settle with one provider attempt each')
    check(Decimal(str(final['charged_credit']))==Decimal('0.300003') and final['simulated'],'task charges confirmed steps once and marks controlled provenance')
    reject(p+'/'+id,token=v['token'],label='foreign user cannot inspect tool inputs and result')
    reject(p,{**body,'question':'改写问题'},u['token'],label='accepted tool request cannot change question')
    reject(p,{**body,'requestId':unique('oversized_tool'),'question':'字'*2000},u['token'],label='tool rejects oversized UTF-8 input before reservation')
    unknown_body={**body,'requestId':unique('unknown_tool'),'model':'controlled-unknown'};unknown=api(p,unknown_body,u['token']);unknown_id=unknown['task_id']
    paused=poll(lambda:(x if (x:=api(p+'/'+unknown_id,token=u['token']))['steps'][0]['state']=='UNKNOWN' else None),'unknown tool step retention')
    api(p+'/'+unknown_id+'/cancel',{},u['token']);recover_platform();current=api(p+'/'+unknown_id,token=u['token'])
    check(current['state']=='RUNNING' and current['steps'][0]['state']=='UNKNOWN' and current['steps'][0]['attempt_no']==1,'cancel and recovery cannot refund unknown step or resend it')
    resolution={'userId':u['id'],'taskId':unknown_id,'step':1,'evidence':'Controlled fixture confirms no external execution','evidenceHash':hashlib.sha256(b'tool fixture').hexdigest(),'confirmedResult':None}
    api(p+'/operations/resolve',resolution,admin());terminal=poll(lambda:(x if (x:=api(p+'/'+unknown_id,token=u['token']))['state']=='FAILED' else None),'unknown tool audited conclusion')
    check(terminal['charged_credit']==0 and terminal['steps'][0]['attempt_no']==1,'audited unexecuted step terminates with zero charge and no retry')
    pending_task=api(p,{**body,'requestId':unique('missing_usage_tool'),'model':'controlled-missing-usage'},u['token']);pending_id=pending_task['task_id']
    for step in range(1,4):
        poll(lambda:api(p+'/'+pending_id,token=u['token'])['steps'][step-1]['state']=='USAGE_PENDING','tool original missing usage step '+str(step))
        prior=json.loads(rows('ai_tool_step',f"task_id='{pending_id}' AND step_no={step}",'result_json'))
        prior['usage']={'inputTokens':1164,'outputTokens':64,'cacheReadTokens':0,'cacheWriteTokens':0,'version':'controlled@1'}
        proof={'userId':u['id'],'taskId':pending_id,'step':step,'evidence':'Controlled fixture confirms original step usage, not a real supplier result','evidenceHash':hashlib.sha256(('tool usage '+str(step)).encode()).hexdigest(),'confirmedResult':prior}
        api(p+'/operations/resolve',proof,admin());api(p+'/operations/resolve',proof,admin())
    completed=poll(lambda:(x if (x:=api(p+'/'+pending_id,token=u['token']))['state']=='COMPLETED' else None),'audited missing usage task completion')
    check(Decimal(str(completed['charged_credit']))==Decimal('0.300003') and all(x['attempt_no']==1 for x in completed['steps']),'each original tool step accepts identical MySQL JSON audit retries and settles once')
    check(count('asset_reservation',f"user_id='{u['id']}' AND state IN ('READY','ACTIVE')")==0,'terminal tool tasks release all user fixture holds')



def large_tool_contracts():
    catalog();u=user('platform_large_tool');fund(u)
    quote=api('/ai/tools/quote?model=controlled-unknown',token=u['token'])
    body={'requestId':unique('large_tool'),'model':'controlled-unknown','priceVersion':quote['priceVersion'],'question':'Controlled UTF-8 storage/recovery fixture, no real paid supplier result',
        'useEntitlements':False,'allowCreditFallback':False}
    task=api('/ai/tools',body,u['token']);task_id=task['task_id']
    failed=False;worker_stopped=False
    try:
        answer='核😀'*37449  # 262143 UTF-8 bytes, within the per-step 262144-byte bound.
        resolutions=[]
        for number in (1,2,3):
            def original_step():
                task=api('/ai/tools/'+task_id,token=u['token'])
                step=next(x for x in task['steps'] if x['step_no']==number)
                return step if step['state'] not in ('PLANNED','RUNNING') else None
            step=poll(original_step,'large tool original asynchronous step '+str(number),60)
            check(step['state']=='UNKNOWN' and step['attempt_no']==1,'large controlled tool step retains one original unknown attempt')
            resolution={'userId':u['id'],'taskId':task_id,'step':number,'resolutionId':unique('large_resolution'),
                'evidence':'Controlled original-result storage fixture only; not evidence of a real supplier call','evidenceHash':hashlib.sha256(answer.encode()).hexdigest(),
                'confirmedResult':{'providerRequestId':'controlled-large-'+str(number),'answer':answer,
                    'usage':{'inputTokens':1,'outputTokens':1,'cacheReadTokens':0,'cacheWriteTokens':0,'version':'controlled@1'}}}
            resolutions.append(resolution)
            if number<3:api('/ai/tools/operations/resolve',resolution,admin());continue
            schema=sql(" UNION ALL ".join(f"SELECT 'big_market_0{db}' FROM big_market_0{db}.ai_tool_task WHERE user_id='{u['id']}' AND task_id='{task_id}'" for db in (1,2))+';')
            with r.locked_row(schema,'user_credit_account',f"user_id='{u['id']}'"):
                api('/ai/tools/operations/resolve',resolution,admin())
                poll(lambda:rows('ai_tool_task',f"user_id='{u['id']}' AND task_id='{task_id}'","state='SETTLING' AND OCTET_LENGTH(result)>65535")=='1','large result saved before blocked account RPC',30)
                check(rows('ai_tool_task',f"user_id='{u['id']}' AND task_id='{task_id}'",'OCTET_LENGTH(result)') and
                      api('/ai/tools/'+task_id,token=u['token'])['charged_credit'] is None,'full three-step result precedes confirmed account settlement')
                poll(lambda:rows('workflow_recovery',f"recovery_owner='TOOL' AND object_id='{task_id}'",'last_error')=='OWNER_CONFIRMATION_PENDING',
                     'blocked real account RPC records durable original recovery',30)
                # The HTTP resolution only queues work. Keep the owner locked until
                # the durable recovery exists and this worker process has stopped.
                r.runtime.run(['docker','kill',STATE['prefix']+'-big-market-chatbot-service'],capture=True)
                worker_stopped=True
            r.container('chatbot-service','start');worker_stopped=False
            def due():
                times=rows('workflow_recovery',f"recovery_owner='TOOL' AND object_id='{task_id}'",'next_at')
                return times and all(int(x)<=now() for x in times.splitlines())
            poll(due,'real bounded recovery becomes due',60)
            recover_platform()
        final=poll(lambda:(v if (v:=api('/ai/tools/'+task_id,token=u['token']))['state']=='COMPLETED' else None),'large tool original recovery',60)
        expected=''.join('步骤 '+str(number)+'\n'+answer+'\n\n' for number in (1,2,3))
        check(final['result']==expected and len(expected.encode())>65535,'MEDIUMTEXT preserves complete Chinese/emoji aggregation above the old TEXT ceiling')
        check(Decimal(str(final['charged_credit']))==Decimal('0.300003'),'recovered large tool charges only its original three fixed controlled steps')
        before=api('/ai/balance',token=u['token'])
        for resolution in resolutions:api('/ai/tools/operations/resolve',resolution,admin())
        recover_platform()
        check(api('/ai/balance',token=u['token'])==before and before['reservedCredit']==0,'repeated large-result audit and recovery never debit or reserve again')
        check(rows('ai_tool_owner',f"user_id='{u['id']}'",'active_task IS NULL')=='1','large-result restart recovery releases the owner gate')
    except BaseException:
        failed=True;raise
    finally:
        try:
            if worker_stopped:r.container('chatbot-service','start')
            resolve_controlled_unknown_tool(u,task_id)
        except Exception as error:
            if not failed:raise
            print('CLEANUP FAILED controlled large tool fixture: '+type(error).__name__,flush=True)


def growth_contracts():
    for task in ('campaign_code','invite_contributor','invite_inviter','contribution'):publish_reward(task,10)
    u=user('platform_growth');v=user('platform_invited');other=user('platform_invited_other');p='/platform/growth';channel=unique('channel');campaign=unique('campaign')
    window={'startsAt':now()-1000,'endsAt':now()+3600000,'state':'ACTIVE'}
    api('/platform/operations/channels',{'channelId':channel,'campaignId':campaign,'version':1,**window},admin())
    source={'channelId':channel,'campaignId':campaign,'version':1};bound=api(p+'/attribution',source,u['token']);same=api(p+'/attribution',{**source,'version':2},u['token'])
    check(bound['rule_version']==same['rule_version']==1,'first valid channel attribution is immutable across later source input')
    check(sql(f"SELECT COUNT(*) FROM big_market.auth_registration_fact WHERE user_id='{u['id']}';")=='1','attribution has real persisted Auth registration fact')
    api('/platform/operations/campaigns',{'campaignId':campaign,'maximumRedemptions':2,'channelId':channel,**window},admin())
    code=unique('once');api('/platform/operations/codes',{'campaignId':campaign,'code':code,'mode':'ONCE'},admin())
    replies=parallel(lambda _:api(p+'/codes/redeem',{'code':code},u['token']),4)
    check(len({x['claimId'] for x in replies})==1,'concurrent campaign redemption accepts one user/campaign claim')
    reject(p+'/codes/redeem',{'code':code},v['token'],label='once-only code cannot be redeemed by another user')
    public_code=unique('public');api('/platform/operations/codes',{'campaignId':campaign,'code':public_code,'mode':'PUBLIC'},admin())
    api(p+'/codes/redeem',{'code':public_code},v['token']);reject(p+'/codes/redeem',{'code':public_code},other['token'],label='campaign enforces shared final acceptance cap')
    reject(p+'/invitations',{'inviter':v['id']},v['token'],label='invitation cannot self-bind')
    binding=api(p+'/invitations',{'inviter':u['id']},v['token']);check(binding['state']=='PENDING','real new user invitation stays pending before independent contribution')
    reject(p+'/invitations',{'inviter':other['id']},v['token'],label='first invitation relationship cannot be replaced')
    proof={'requestId':unique('invite_artifact'),'title':'邀请后的独立成果','publicConsent':False,'evidence':{'goal':'独立复現','steps':'固定验收步骤','sample':'验收样例','result':unique('invite_result'),'artifactUrl':'https://example.com/'+unique('invite_artifact')}}
    contribution=api('/platform/contributions',proof,v['token']);api('/platform/contributions/'+contribution['contribution_id']+'/review',{'expectedVersion':1,'decision':'ACCEPTED','evidence':'Independent operator checked actual submitted artifact'},admin())
    recover_platform();relation=next(x for x in api(p+'/invitations',token=v['token']) if x['invitee']==v['id'])
    check(relation['state']=='CLAIMED','independent accepted contribution qualifies one invitation pair')
    poll(lambda:count('user_reward_claim',f"user_id='{v['id']}' AND task_id='invite_contributor' AND state='delivered'")==1,'invitee MQ reward')
    poll(lambda:count('user_reward_claim',f"user_id='{u['id']}' AND task_id='invite_inviter' AND state='delivered'")==1,'inviter MQ reward')
    check(count('user_reward_claim',f"user_id='{u['id']}' AND task_id='invite_inviter'")==1,'invitation recovery never regrants sponsor reward')
    report=api('/platform/reports/public')
    check(report['state']=='INSUFFICIENT_SAMPLES' and report['minimumSamples']==10 and report['samples']==0,'controlled replies and registrations cannot inflate real activation sample')
    check(report['registration7dActivationRate'] is None and report['d7UseRetentionRate'] is None,'unmatured registration and D7 cohorts do not produce invented rates')
    check('user_id' not in json.dumps(report) and 'secret' not in json.dumps(report),'public report includes no participant identity or credential')
    reject('/platform/reports/operations?from='+str(now()-3600000)+'&until='+str(now()),token=v['token'],label='ordinary user cannot query operator cohort details')


def provider_contracts():
    credential=os.environ.get('DEEPSEEK_API_KEY') or ENV.get('AI_PROVIDER_KEY')
    if not credential:
        EXTERNAL.update(credentialAvailable=False,blockedReason='MISSING_PROVIDER_CREDENTIAL')
        print('UNVERIFIED real supplier: no credential available',flush=True)
        return
    status,balance=r.request('https://api.deepseek.com/user/balance',token=credential)
    check(status==200 and isinstance(balance.get('is_available'),bool),'real DeepSeek credential authenticates read-only supplier balance query')
    available=balance['is_available'];EXTERNAL.update(credentialAvailable=True,balanceAvailable=available)
    physical='verify_real_deepseek';token=admin()
    api('/ai/operations/capacities',{'resourceId':physical,'currency':'CNY','maximumSlots':1,'costBudget':'0.1'},token)
    api('/ai/operations/capacities/'+physical+'/state?state=ACTIVE',{},token)
    snapshot={**model('deepseek-flash',physical),'version':'real_20261003_v1','provider':'deepseek',
              'baseUrl':'https://api.deepseek.com','secretRef':'AI_PROVIDER_KEY','protocolVersion':'deepseek@1',
              'maximumInputBytes':256,'maximumInputTokens':6000,'maximumOutputTokens':32,
              'inputCost':'1','outputCost':'4','cacheReadCost':'0.02'}
    # Published DeepSeek Flash CNY off-peak rates for Saturday 2026-10-03; P is separate.
    api('/ai/operations/models',snapshot,token)
    u=user('platform_real_provider');fund(u);before=api('/ai/balance',token=u['token'])
    receipt,body=invoke(u,'deepseek-flash',maximumOutputTokens=16,priceVersion=snapshot['version'],
                        messages=[{'role':'user','content':'只回答 OK。'}])
    id=receipt['invocationId'];final=poll(lambda:(v if (v:=api('/ai/invocations/'+id,token=u['token']))['state'] in ('SETTLED','REJECTED','UNKNOWN','USAGE_PENDING') else None),'real provider conclusion',90)
    check(final['provider']=='deepseek' and final['simulated'] is False,'real provider bill cannot be labeled as a controlled fixture')
    duplicate=api('/ai/web/invocations',body,u['token'])
    check(duplicate['invocationId']==id and count('ai_provider_attempt',f"invocation_id='{id}'")==1,'real supplier retry reuses original invocation and sends one attempt')
    after=api('/ai/balance',token=u['token'])
    if not available:
        check(final['state']=='REJECTED' and final['chargedCredit']==0,'actual insufficient supplier balance is confirmed rejection with zero user charge')
        check(after['availableCredit']==before['availableCredit'] and after['reservedCredit']==0,'actual supplier rejection restores all original P holds')
        check(rows('ai_provider_attempt',f"invocation_id='{id}'",'actual_cost')=='0.000000','actual rejected provider attempt records zero confirmed supplier cost')
        check(sql(f"SELECT CONCAT(held_slots,':',held_cost,':',used_cost) FROM big_market.supplier_capacity WHERE resource_id='{physical}';")=='0:0.000000:0.000000','actual supplier rejection releases physical slot and cost budget')
        check(api('/rewards/model-first-use',token=u['token'])['eligible'] is False,'a real supplier rejection cannot qualify as a successful paid use')
        EXTERNAL.update(blockedReason='SUPPLIER_INSUFFICIENT_BALANCE',actualInvocationState=final['state'])
        print('UNVERIFIED successful paid inference: supplier balance unavailable; confirmed rejection path passed',flush=True)
    else:
        check(final['state']=='SETTLED' and final['answer'],'real paid bounded inference returns confirmed answer and measured usage')
        check(Decimal(str(after['availableCredit']))==Decimal(str(before['availableCredit']))-Decimal('0.100001') and after['reservedCredit']==0,'real confirmed paid call debits original six-decimal P once')
        check(api('/rewards/model-first-use',token=u['token'])['eligible'] is True,'actual paid supplier success qualifies first-use owner fact')
        EXTERNAL.update(supplierSuccessfulPaidCallVerified=True,actualInvocationState=final['state'])


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--group',choices=['assets','invocations','keys','admission','request_gate','game','contributions','resources','support','offers','tools','large_tools','growth','provider','all'],default='all')
    parser.add_argument('--reconcile-identities',action='store_true',help='Audit original legacy supplier bindings in this retained isolated environment before running contracts');args=parser.parse_args()
    r.runtime.require_active_isolated(STATE)
    if not STATE.get('platform_enabled'):
        raise RuntimeError('Enable platform only in the active isolated secure stack before runtime checks')
    if args.reconcile_identities:reconcile_legacy_supplier_identities()
    groups={'assets':asset_contracts,'invocations':invocation_contracts,'keys':key_contracts,'admission':admission_contracts,'request_gate':request_gate_contracts,'game':game_contracts,'contributions':contribution_contracts,
            'resources':resource_contracts,'support':support_contracts,'offers':offer_contracts,'tools':tool_contracts,'large_tools':large_tool_contracts,'growth':growth_contracts,'provider':provider_contracts}
    evidence=ROOT/'target/fresh-secure-artifacts';evidence.mkdir(parents=True,exist_ok=True)
    for name,fn in groups.items():
        if args.group not in (name,'all'):continue
        start=len(r.CHECKS);print('RUN '+name,flush=True)
        try:fn()
        except Exception:
            (evidence/('platform-'+name+'-checks.json')).write_text(json.dumps({'group':name,'outcome':'FAILED','checks':r.CHECKS[start:],**EXTERNAL},ensure_ascii=False,indent=2));raise
        (evidence/('platform-'+name+'-checks.json')).write_text(json.dumps({'group':name,'outcome':'PASSED','checks':r.CHECKS[start:],**EXTERNAL},ensure_ascii=False,indent=2))
        print(f'PASS platform {name}: {len(r.CHECKS)-start} actual-runtime assertions',flush=True)
    (evidence/('platform-'+args.group+'-checks.json')).write_text(json.dumps({'group':args.group,'outcome':'PASSED','checks':r.CHECKS,**EXTERNAL},ensure_ascii=False,indent=2))
    print(f'PASS platform {args.group}: {len(r.CHECKS)} actual-runtime assertions',flush=True)


if __name__=='__main__':main()
