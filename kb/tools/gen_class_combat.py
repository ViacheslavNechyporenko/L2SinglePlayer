# -*- coding: utf-8 -*-
"""
Core 19.11 (user 18-19.11 quiz): kb\\class_combat.json - the combat profile of every Interlude class from the datapack
(server\\game\\data\\stats\\skills + players\\skillTrees): role, the skill ids by use (close, nuke, slow, stun, root, weaken,
vortex, dot, fear, sleep, silence, paralyze, cancel, aoe, aoe_control, behind, bluff, taunt, burst, gap, charge, fightToggles),
"never" (damage skills far weaker than the best of their kind at the class's max level). Run: python kb\\tools\\gen_class_combat.py
(after a datapack change; overwrites hand edits of the JSON and docs\\class_combat_table.md); then edit the JSON by hand if needed - the server reads it at start and on //aibot reload.
"""
import re, json, glob, os, xml.etree.ElementTree as ET
ROOT=os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SK=os.path.join(ROOT,'server','game','data','stats','skills')+os.sep
TR=os.path.join(ROOT,'server','game','data','stats','players','skillTrees')+os.sep
skills={}
def tval(text, tables, lvl):
    if text is None: return None
    text=text.strip()
    if text.startswith('#'):
        arr=tables.get(text)
        if not arr: return None
        return arr[min(lvl,len(arr))-1]
    return text
for f in sorted(glob.glob(SK+'*.xml')):
    root=ET.parse(f).getroot()
    for s in root.findall('skill'):
        sid=int(s.get('id')); levels=int(s.get('levels','1'))
        tables={t.get('name'):t.text.split() for t in s.findall('table')}
        d={'id':sid,'name':s.get('name'),'levels':levels}
        for tag in ['operateType','targetType','affectScope','castRange','effectRange','hitTime','reuseDelay','power','mpConsume','abnormalType','isDebuff','isMagic','magicLevel','abnormalTime','affectLimit','fanRange','coolTime','nextAction']:
            el=s.find(tag)
            if el is not None:
                d[tag]=tval(el.text,tables,levels)
                d[tag+'_1']=tval(el.text,tables,1)
        eff=s.find('effects')
        d['effects']=[e.get('name') for e in eff.findall('effect')] if eff is not None else []
        if eff is not None and not d.get('power'):
            for e in eff.findall('effect'):
                pe=e.find('power')
                if pe is not None and pe.text:
                    d['power']=tval(pe.text,tables,levels); d['power_1']=tval(pe.text,tables,1); break
        cc=s.find('chargeConsume')
        if cc is not None: d['chargeConsume']=tval(cc.text,tables,levels)
        se=s.find('selfEffects')
        d['selfEffects']=[e.get('name') for e in se.findall('effect')] if se is not None else []
        conds=s.find('conditions')
        d['conds']=[c.get('name') for c in conds.findall('condition')] if conds is not None else []
        skills[sid]=d
trees={}
for f in glob.glob(TR+'*'+os.sep+'*.xml'):
    root=ET.parse(f).getroot()
    for t in root.findall('skillTree'):
        cid=int(t.get('classId')); parent=t.get('parentClassId')
        cls=os.path.basename(f)[:-4]
        lst={}
        for s in t.findall('skill'):
            sid=int(s.get('skillId')); lv=int(s.get('skillLevel')); gl=int(s.get('getLevel'))
            cur=lst.get(sid)
            if cur is None or lv>cur['maxLv']:
                lst[sid]={'maxLv':lv,'maxAt':gl,'firstAt':cur['firstAt'] if cur else gl}
            if cur and gl<cur['firstAt']: lst[sid]['firstAt']=gl
        trees[cid]={'name':cls,'parent':int(parent) if parent else None,'skills':lst}
D={'skills':{str(k):v for k,v in skills.items()},'trees':{str(k):v for k,v in trees.items()}}

import json
D=json.load(open('/home/claude/tools/skilldata.json'))
S={int(k):v for k,v in D['skills'].items()}; T={int(k):v for k,v in D['trees'].items()}
ROLE={}
def r(role, ids):
    for i in ids: ROLE[i]=role
r('WARRIOR',[0,18,31,44,53,1,2,88,3,89,21,100,34,107,45,46,113,47,48,114,54,55,117,56,57,118])
r('TANK',[4,5,6,90,91,19,20,99,32,33,106])
r('DAGGER',[7,8,93,22,23,101,35,36,108])
r('ARCHER',[9,92,24,102,37,109])
r('NUKER',[10,25,38,49,11,12,94,26,27,103,39,40,110,13,95])
r('SUMMONER',[14,96,28,104,41,111])
r('HEALER',[15,16,97,29,30,105,42,43,112])
r('BUFFER',[17,98,50,51,115,52,116])
GOLEM={56,57,118}; NECRO={13,95}; BUFFMELEE={21,100,34,107}
MAGIC_DMG={'MagicalDamage','HpDrain','MagicalAttackMp','MagicalSoulAttack','DeathLink','MagicalAttackByAbnormal','HpDrainBySkill'}
PHYS_DMG={'PhysicalDamage','FatalBlow','Backstab','EnergyAttack','EnergyDamage','SoulBlow','PhysicalSoulAttack','PhysicalAttackHpLink'}
AREA={'AREA','AURA','FRONT_AREA','BEHIND_AREA','FRONT_AURA','BEHIND_AURA','AREA_SUMMON','GROUND','AREA_CORPSE_MOB','AREA_UNDEAD'}
FRIENDLY={'SELF','PARTY','CLAN','PARTY_MEMBER','PARTY_NOTME','SERVITOR','PARTY_CLAN','CORPSE_MOB','PC_BODY','CORPSE','CORPSE_CLAN','OWNER_PET','SUMMON','PARTY_OTHER','CLAN_MEMBER','ALLY'}
def chain(cid):
    out=[]
    while cid is not None and cid in T:
        out.append(cid); cid=T[cid]['parent']
    return out
def allskills(cid):
    res={}
    for c in reversed(chain(cid)):
        for sid,v in T[c]['skills'].items():
            sid=int(sid); old=res.get(sid)
            res[sid]={'maxLv':v['maxLv'],'firstAt':min(v['firstAt'],old['firstAt']) if old else v['firstAt'],'maxAt':v['maxAt']}
    return res
def num(x,d=0):
    try: return float(x)
    except: return d
def kind(s):
    eff=set(s['effects'])
    if eff & MAGIC_DMG: return 'm'
    if eff & PHYS_DMG: return 'p'
    return None
def cat(s):
    eff=set(s['effects']); ab=(s.get('abnormalType') or ''); tt=s.get('targetType') or ''; op=s.get('operateType') or ''
    rng=num(s.get('castRange'),0); re=num(s.get('reuseDelay'),0)
    if op not in ('A1','A2','A3'): return None
    if eff & {'Summon','Resurrection','Sweeper','Spoil','Harvesting','Sow','OpenCommonRecipeBook','OpenDwarfRecipeBook'}: return None
    if tt in FRIENDLY: return None
    dmg = kind(s) is not None
    debuff = ('Debuff' in eff) or (s.get('isDebuff')=='true') or bool(eff & {'Stun','Sleep','Root','Fear','Mute','PhysicalMute','Paralyze','DispelByCategory','DamOverTime','ManaDamOverTime','Bluff','TargetCancel','Petrification','BlockActions'})
    if not dmg and not debuff and not (eff & {'GetAgro','TargetMe','AddHate'}): return None
    if 'Backstab' in eff: return 'behind'
    if 'Bluff' in eff and not dmg: return 'bluff'
    if ab=='TARGET_LOCK' or 'GetAgro' in eff: return 'taunt'
    if tt in AREA:
        return 'aoe' if dmg else ('aoe_control' if ab in ('STUN','SLEEP','ROOT_MAGICALLY','ROOT_PHYSICALLY','TURN_FLEE','SPEED_DOWN') else None)
    if ab=='STUN' or 'Stun' in eff: return 'stun'
    if dmg:
        if re>60000: return 'burst'
        if rng and rng<=200 and kind(s)=='m': return 'close'
        if ab=='SPEED_DOWN': return 'slow'
        if ab.startswith('MULTI_DEBUFF'): return 'vortex'
        return 'nuke'
    if ab=='SPEED_DOWN': return 'slow'
    if ab.startswith('ROOT') or 'Root' in eff: return 'root'
    if ab=='SLEEP' or 'Sleep' in eff: return 'sleep'
    if ab=='TURN_FLEE' or 'Fear' in eff: return 'fear'
    if ab.startswith('SILENCE') or 'Mute' in eff or 'PhysicalMute' in eff: return 'silence'
    if ab.startswith('PARALYZE') or 'Paralyze' in eff or 'Petrification' in eff: return 'paralyze'
    if 'DispelByCategory' in eff: return 'cancel'
    if (eff & {'DamOverTime','ManaDamOverTime'}): return 'dot'
    if 'Debuff' in eff or s.get('isDebuff')=='true': return 'weaken'
    return None
ROLEINFO={
 'WARRIOR':{'kite':False,'keep':0,'priority':4},
 'TANK':{'kite':False,'keep':0,'priority':5},
 'DAGGER':{'kite':False,'keep':0,'priority':2},
 'ARCHER':{'kite':True,'keep':650,'near':300,'priority':2},
 'NUKER':{'kite':True,'keep':650,'near':250,'priority':1},
 'SUMMONER':{'kite':True,'keep':700,'near':350,'priority':1},
 'HEALER':{'kite':True,'keep':700,'near':350,'priority':0},
 'BUFFER':{'kite':True,'keep':650,'near':300,'priority':3},
}
ORDER=['close','nuke','slow','stun','root','weaken','vortex','dot','fear','sleep','silence','paralyze','cancel','aoe','aoe_control','behind','bluff','taunt','burst']
classes={}; table=[]
for cid in sorted(T):
    if cid not in ROLE: continue
    sk=allskills(cid)
    groups={}
    for sid,v in sk.items():
        s=S.get(sid)
        if not s: continue
        c=cat(s)
        if c is None: continue
        if c=='sleep' and s['name']=='Sleep' and ROLE[cid] in ('NUKER','SUMMONER'): continue  # user 25.12: a mage never sleeps one enemy (Sleeping Cloud - aoe_control - stays)
        groups.setdefault(c,[]).append(sid)
    # power order for damage groups; best per kind among reuse<=10s single-target
    best={'m':0,'p':0}
    for c in ('nuke','close','slow','vortex','stun'):
        for sid in groups.get(c,[]):
            s=S[sid]; k=kind(s)
            if k and num(s.get('reuseDelay'),0)<=(10000 if k=='m' else 30000): best[k]=max(best[k],num(s.get('power')))
    never=[]
    for c in ('nuke','close','slow'):
        for sid in groups.get(c,[]):
            s=S[sid]; k=kind(s)
            if k and best[k]>0 and 0<num(s.get('power'))<(0.45 if k=='m' else 0.30)*best[k]:
                never.append(sid)
    for c in list(groups):
        if c in ('nuke','close','aoe','vortex','burst','slow','stun'):
            groups[c].sort(key=lambda sid:-num(S[sid].get('power')))
        else:
            groups[c].sort(key=lambda sid:sk[sid]['firstAt'])
    e={'name':T[cid]['name'],'role':ROLE[cid]}
    for c in ORDER:
        if c in groups: e[c]=groups[c]
    charge=[sid for sid in (8,50) if sid in sk]
    if charge: e['charge']=charge
    gap=[sid for sid in (4,230) if sid in sk]
    if gap: e['gap']=gap
    if cid in NECRO: e['fightToggles']=[1262]
    if cid in GOLEM: e['pet']='golem'
    if ROLE[cid]=='SUMMONER': e['pet']='servitor'; e['ownNukes']=False
    if cid in NECRO: e['pet']='undead'
    if cid in BUFFMELEE: e['buffer']=True
    if never: e['never']=sorted(set(never))
    classes[str(cid)]=e
names={}
for e in classes.values():
    for c,v in e.items():
        if isinstance(v,list):
            for sid in v: names[str(sid)]=S[sid]['name']
out={'_comment':'Core 19.11 (user 18-19.11 quiz): combat profiles by class - lists of skill ids by use; ARCHITECTURE 18zf. Written by kb\\tools\\gen_class_combat.py from the datapack skill trees, edit by hand: the server reads it at start and on //aibot reload. Runtime also drops a damage skill weaker than 45% (magic) / 30% (physical) of the best known one of its kind at the bot\'s own skill levels.',
     'roles':ROLEINFO,'classes':classes,'names':names}
json.dump(out,open(os.path.join(ROOT,'kb','class_combat.json'),'w',encoding='utf-8'),indent=1,ensure_ascii=False)
print('kb\\class_combat.json:', len(classes), 'classes,', len(names), 'skills')

# ---- docs\class_combat_table.md: the table for the user (class -> role -> skills by use -> "never")
C=out
T={int(k):v for k,v in D['trees'].items()}
names=C['names']
RU={'WARRIOR':'воин','TANK':'танк','DAGGER':'даггер/лучник (по оружию)','ARCHER':'лучник','NUKER':'маг','SUMMONER':'саммонер','HEALER':'хил','BUFFER':'баффер'}
def nm(ids, never):
    return ', '.join(names[str(i)] for i in ids if i not in never) or '—'
tier={}
for cid in T:
    t=0; c=cid
    while T[c]['parent'] is not None: t+=1; c=T[c]['parent']
    tier[cid]=t
lines=['# Бой v2: наборы скиллов по классам (Core 19.11)','',
 'Сгенерировано `kb\\tools\\gen_class_combat.py` из датапака; файл `kb\\class_combat.json` правится руками без сборки (сервер читает при старте и по `//aibot reload`).',
 'Плюс правило силы в игре: урон-скилл слабее 45 % (магия) / 30 % (физика) самого сильного своего вида (на текущих уровнях скиллов бота) не используется.',
 'Колонки: **Атаки** — основные одиночные (по силе); **В упор** — быстрые ближние маговские; **Контроль** — замедления, станы, корни, сон, страх, молчание, паралич; **Ослабление** — Surrender, проклятия, вортексы, ДоТ, снятие бафов; **Особое** — удар в спину, обманный, агро, рывки, заряды, тогглы, пет; **Не использует** — устаревшие слабые.','']
for t,title in [(2,'Вторые профессии'),(3,'Третьи профессии (добавки к второй)')]:
    lines += ['## '+title, '', '| Класс | Роль | Атаки | В упор | Контроль | Ослабление | Особое | Не использует |', '|---|---|---|---|---|---|---|---|']
    for cid in sorted(T):
        if tier.get(cid)!=t or str(cid) not in C['classes']: continue
        e=C['classes'][str(cid)]; never=set(e.get('never',[]))
        par=C['classes'].get(str(T[cid]['parent']),{}) if t==3 else {}
        diff=lambda k: [i for i in e.get(k,[]) if i not in par.get(k,[])]
        atk=nm(diff('nuke')+diff('burst'),never)
        close=nm(diff('close'),never)
        ctrl=nm(diff('slow')+diff('stun')+diff('root')+diff('sleep')+diff('fear')+diff('silence')+diff('paralyze')+diff('aoe_control'),never)
        weak=nm(diff('weaken')+diff('vortex')+diff('dot')+diff('cancel'),set())
        sp=[label+': '+nm(diff(k),set()) for k,label in [('behind','в спину'),('bluff','обманный'),('taunt','агро'),('gap','рывок'),('charge','заряды'),('fightToggles','в бою')] if diff(k)]
        if t==2 and e.get('pet'): sp.append('пет: '+{'servitor':'главный (сам только дебафы)','golem':'голем','undead':'нежить'}.get(e['pet'],e['pet']))
        nev=', '.join(names[str(i)] for i in sorted(never) if i not in set(par.get('never',[]))) or '—'
        lines.append(f"| {e['name']} | {RU[e['role']]} | {atk} | {close} | {ctrl} | {weak} | {'; '.join(sp) or '—'} | {nev} |")
    lines.append('')
open(os.path.join(ROOT,'docs','class_combat_table.md'),'w',encoding='utf-8').write('\n'.join(lines))
print('docs\\class_combat_table.md written')
