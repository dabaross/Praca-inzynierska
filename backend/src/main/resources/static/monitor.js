'use strict';
const el = id => document.getElementById(id);
const fmt = value => value == null ? '–' : value.toLocaleString('pl-PL', {maximumFractionDigits: 2});
const date = value => new Date(value).toLocaleString('pl-PL');
const rate = (w, key) => w[key] * 5000 / w.durationMs;
let archiveSelection = '';
let sessions = [], models = [], active, ready = false, changing = false, generation = 0;
const states = {legacy:'Dane sprzed zmiany', no_model:'Brak oceny: brak modelu', training:'Dane uczące',
    no_beacon:'Brak oceny: brak ramek Beacon'};
const verdict = row => row.state === 'evaluated' ? (row.mlAlert ? 'Anomalia' : 'Brak anomalii') : states[row.state];

async function request(path, options) {
    const response = await fetch('/api/' + path,{cache:'no-store',...options});
    if (!response.ok) throw new Error('Żądanie odrzucone (' + response.status + ').');
    return response.status === 204 ? null : response.json();
}
function select(id, items) {
    const node = el(id), prev = node.value;
    node.replaceChildren(...items.map(([value,label]) => new Option(label,String(value))));
    if (items.some(([v]) => String(v) === prev)) node.value = prev;
}
function buttons() {
    const training = el('purpose').value === 'training';
    for (const opt of el('scenario').options) opt.disabled = training && ['deauth','disassoc'].includes(opt.value);
    if (el('scenario').selectedOptions[0].disabled) el('scenario').value = 'normal';
    const chosen = models.find(m => String(m.id) === el('models').value);
    const available = ready && !changing;
    el("export").disabled = !available || !el("archive").value;
    el('models').disabled = !!active;
    el('threshold').disabled = !!active;
    el('start').disabled = !available || !!active || !el('name').value.trim() || (!training && !chosen);
    el('stop').disabled = !available || !active;
    el('train').disabled = !available || !!active || !el('training').value;
    el('revise').disabled = !available || !!active || !chosen || !(Number(el('threshold').value)>0);
    el('sessionHelp').textContent = active ? 'Trwa sesja: ' + active.name : 'Aby rozpocząć, podaj nazwę. Kalibracja i ocena wymagają modelu.';
    el('modelHelp').textContent = active ? 'Zakończ sesję, aby zmienić model lub próg.' :
        !el('training').value ? 'Zakończ sesję uczącą z co najmniej 30 oknami z Beacon.' : 'Nowa wersja modelu zachowuje wcześniejsze wyniki.';
    el('modelInfo').textContent = chosen ? 'Model '+chosen.id+' · sesja ucząca '+chosen.training_session+' · przyjęte '+chosen.accepted+
        ' · pominięte '+chosen.skipped+' · k = '+chosen.k+' · próg '+fmt(chosen.threshold)+' · skale '+fmt(chosen.deauth_scale)+' / '+fmt(chosen.disassoc_scale) : 'Brak modelu.';
}
function plot(rows) {
    const svg = el('chart'); svg.replaceChildren();
    function draw(tag,attrs,label) {
        const node = document.createElementNS('http://www.w3.org/2000/svg',tag);
        for (const [k,v] of Object.entries(attrs)) node.setAttribute(k,v);
        if(label != null) node.textContent = label;
        svg.append(node);
    }
    const max = Math.max(1,...rows.flatMap(({window:w})=>[rate(w,'deauth'),rate(w,'disassoc')]));
    const first = rows.length ? Date.parse(rows.at(-1).window.receivedAt) : 0;
    const last = rows.length ? Date.parse(rows[0].window.receivedAt) : 0;
    for(const fraction of [0,.5,1]) {
        const y=170-fraction*130;
        draw('line',{x1:55,x2:800,y1:y,y2:y,stroke:'#d3dce7'});
        draw('text',{x:48,y:y+4,'text-anchor':'end'},fmt(max*fraction));
    }
    draw('text',{x:55,y:20},'Ramki / 5 s');
    draw('text',{x:420,y:216,'text-anchor':'middle'},'Czas odbioru');
    if (!rows.length) return;
    for (const [x,t,anchor] of [[55,first,'start'],[800,last,'end']])
        draw('text',{x,y:190,'text-anchor':anchor},new Date(t).toLocaleTimeString('pl-PL'));
    for (const row of rows) {
        const w=row.window,x=62+730*(Date.parse(w.receivedAt)-first)/Math.max(1,last-first);
        for(const [key,offset] of [['deauth',-3],['disassoc',1]]) {
            const h=130*rate(w,key)/max;
            draw('rect',{x:x+offset,y:170-h,width:3,height:Math.max(1,h),fill:'var(--'+key+')'});
        }
        if(row.mlAlert) draw('circle',{cx:x,cy:30,r:3,fill:'#b32b37'});
    }
}
function render(rows) {
    const latest=rows[0], w=latest?.window;
    el('time').textContent=w ? date(w.receivedAt) : 'Oczekiwanie na pierwsze okno.';
    for(const k of ['deauth','disassoc']) el(k).textContent=w ? fmt(rate(w,k)) : '–';
    el('score').textContent=fmt(latest?.score);
    el('verdict').textContent=latest ? verdict(latest) : '–';
    el('verdict').className=latest?.mlAlert ? 'alert' : '';
    plot(rows);
    el('history').replaceChildren(...rows.map(row=>{
        const w=row.window,tr=document.createElement('tr');
        for(const value of [date(w.receivedAt),w.durationMs,w.beacon,w.deauth,w.disassoc,w.retry,fmt(row.score),verdict(row),
            row.gapBeforeMs == null ? '–' : fmt(row.gapBeforeMs/1000)+' s']) tr.insertCell().textContent=value;
        return tr;
    }));
}
function clearView() {
    ready=false; sessions=[]; models=[]; active=null;
    for(const id of ['archive','training','models']) select(id,[]);
    el('summary').textContent=''; render([]); buttons();
}
async function refresh() {
    if(changing) return;
    const version=++generation;
    try {
        const [streams,connection]=await Promise.all([request('streams'),request('status')]);
        if(version!==generation) return;
        el('httpState').textContent='Aplikacja dostępna';
        el('mqttState').textContent=connection.mqttConnected?'Broker MQTT połączony':'Brak połączenia z brokerem MQTT. Ponawianie połączenia';
        select('stream',streams.map(s=>[new URLSearchParams(s).toString(),s.sensorId+' · '+s.bssid+' · kanał '+s.channel]));
        const q=el('stream').value;
        if(!q) { el('freshState').textContent='Brak nowych danych z sensora'; clearView(); el('status').textContent='Oczekiwanie na pierwsze okno z sensora.'; return; }
        const [ss,mm,live]=await Promise.all(['sessions','models','windows'].map(p=>request(p+'?'+q)));
        if(version!==generation) return;
        sessions=ss; models=mm; active=ss.find(s=>!s.ended_at);
        const label=s=>[s.id,s.name+' · '+date(s.started_at)];
        select('archive',[['','Podgląd na żywo'],...ss.filter(s=>s.ended_at).map(label)]);
        select('training',ss.filter(s=>s.ended_at && s.purpose==='training' && s.accepted>=30).map(label));
        select('models',mm.map(m=>[m.id,'Model '+m.id+' · próg '+fmt(m.threshold)]));
        if(active) el('models').value=active.model_id ?? '';
        if (ss.some(s=>String(s.id)===archiveSelection && s.ended_at)) el('archive').value=archiveSelection;
        const historical=el('archive').value;
        const results=historical ? await request('windows?'+q+'&sessionId='+historical) : live;
        if(version!==generation) return;
        const selected=historical ? ss.find(s=>String(s.id)===historical) : active;
        el('summary').textContent=selected ? 'Okna: '+selected.total+' · ocenione: '+selected.evaluated+
            ' · nieocenione: '+selected.unevaluated+' · alarmy: '+selected.alarms : '';
        const latest=live.windows[0]?.window;
        el('freshState').textContent=latest && Date.now()-Date.parse(latest.receivedAt)<15000?'Dane aktualne':'Brak nowych danych z sensora';
        el('status').textContent=(new URLSearchParams(q).get('sensorId').startsWith('demo-')?'Dane syntetyczne. ':'')+
            (latest?'Ostatni odbiór: '+date(latest.receivedAt):'');
        render(results.windows); ready=true; buttons();
    } catch(error) {
        if(version!==generation) return;
        clearView(); el('status').textContent=''; el('httpState').textContent='Brak połączenia z aplikacją';
        el('mqttState').textContent='Stan brokera nieznany'; el('freshState').textContent='Aktualność nieznana';
    }
}
async function action(path,body,extra='') {
    if(!ready || changing) return;
    changing=true; ++generation; el('stream').disabled=true; buttons(); el('error').textContent='';
    try {
        const id=await request(path+'?'+el('stream').value+extra,{method:'POST',
            headers:{'Content-Type':'application/json'},body:body===undefined?undefined:JSON.stringify(body)});
        if(path.startsWith('models')) el('models').replaceChildren(new Option('Model '+id,id));
    } catch(error) {el('error').textContent=error.message;}
    finally {changing=false; el('stream').disabled=false; await refresh();}
}
el('start').onclick=()=>action('sessions',{name:el('name').value,note:el('note').value,purpose:el('purpose').value,
    scenario:el('scenario').value,modelId:el('purpose').value==='training'?null:Number(el('models').value)});
el('stop').onclick=()=>action('sessions/'+active.id+'/stop');
el('train').onclick=()=>action('models',undefined,'&sessionId='+el('training').value);
el('revise').onclick=()=>action('models/'+el('models').value+'/threshold',undefined,'&threshold='+encodeURIComponent(el('threshold').value));
el('stream').onchange=()=>{archiveSelection=''; clearView();refresh();};
el('export').onclick=()=>{ if(ready && el('archive').value) location.href='/api/sessions/'+el('archive').value+'/csv?'+el('stream').value; };
el('archive').onchange=()=>{archiveSelection=el('archive').value;refresh();};
for(const id of ['purpose','name','models','threshold','training']) el(id).oninput=buttons;
refresh(); setInterval(refresh,5000);
