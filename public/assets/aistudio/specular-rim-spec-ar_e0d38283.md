# الحافة اللامعة (Specular Rim) — المواصفة الكاملة كما هي منفَّذة في QRFerry

> هذا الملف أدقّ وأعمق من الأمر التوجيهي السابق. الأمر السابق كان يصف **تقريبًا** بـCSS Gradient؛
> ما هو منفَّذ فعلًا (ومنشور في الإصدارات الأخيرة) هو **حساب فيزيائي لكثافة الضوء على كل بكسل من الحلقة**،
> مع معالجة للتحويلات والأداء وحالات إمكانية الوصول. الفروق موثّقة في القسم 0.

---

## 0) ما كان ناقصًا في الأمر السابق (خلاصة الفروق)

| # | كان في الأمر السابق | المنفَّذ فعليًا | لماذا يهم |
|---|---|---|---|
| 1 | تدرّج CSS بمحطات تُقرَّب بـ`min(12px,8%)` | حساب `I(n)` على كل بكسل من حقل المسافة الموقّعة | الحواف المستقيمة تأخذ 0.1275 (علوي) و0.095 (سفلي) بدقة، بلا تقريب |
| 2 | «منتصف الحافة العلوية بين 0.06 و0.13» | القيمة **بالضبط 0.1275** علويًا و**0.095** سفليًا | قابل للفحص برقم واحد لا بمجال |
| 3 | الزوايا 0.60 و0.34 فقط | الزاويتان الأخريان: 0.06 بالضبط (أعلى‑يمين وأسفل‑يسار) | الحلقة تكتمل على 360° بلا انقطاع |
| 4 | دوران العنصر: `135° − ρ` | تحويل العمودي بالمصفوفة العكسية المنقولة (inverse transpose) لكل الآباء | يصحّح أيضًا **القياس غير المتناسب** `scale(1.3,1.15)` الذي لا يغطيه أي تدرّج CSS |
| 5 | سماكة 1px منطقي | 1px **في فضاء الشاشة** مهما كان `scale` العنصر (أخذ عينات أعلى محليًا) | لا تُصبح الحلقة شعرة مزدوجة عند التكبير أو تختفي عند التصغير |
| 6 | `::after` واحد | `<canvas>` لكل عنصر يُحقن ويُزال تلقائيًا | لا تصادم مع أي `::after`/`::before` في المشروع، ولا تُستبدل زخرفة موجودة |
| 7 | لا شيء عن الأداء | أخذ عينات على **حزام** الحافة فقط (العمل ∝ المحيط لا المساحة) + إبطال الرسم بمفتاح `w,h,r,dpr,matrix` | 40+ حلقة على شاشة واحدة بلا تكلفة إطارات |
| 8 | لا شيء عن التوقيت | رسم في **microtask** عند تغيّر أنماط inline (نوابض JS) لا في RAF متأخر بإطار | الحلقة لا «تتأخر» عن حركة الكبسولة |
| 9 | لا شيء عن ملكية الحافة | تعطيل حافة المكتبة الأصلية (Glisse `paintRim`) عبر `--qf-specular-rim: physical` | لا حلقتان على حافة واحدة (وهو أسوأ عيب بصري ممكن) |
| 10 | لا شيء عن الحاوية | العنصر المستضيف يجب أن يكون `position: relative` ويُضاف تلقائيًا | الحلقة تُرسم بإحداثيات العنصر نفسه بلا انزياح |
| 11 | لا شيء عن إمكانية الوصول | مفتاح `--rim` (0..1) × `.85` للمتداخل × `.5` عند `prefers-reduced-transparency` | اللمعة قابلة للتخفيض من الإعدادات وللوصولية |
| 12 | «لا تضعها على البطاقات» فقط | قائمة **opt-in** صريحة + استثناء فعلي (`.lf-seg`) يُخفي الحلقات | الحافة لا تتسرّب إلى بطاقة أو شريط كاميرا أو صفحة مسح |

---

## 1) النموذج الرياضي (هو المرجع، لا التدرّج)

اتجاه الضوء ثابت بالنسبة للشاشة، من أعلى اليسار:

```
L = ( −1/√2 , −1/√2 ) = ( −0.70710678 , −0.70710678 )      // المحور y لأسفل
```

لكل نقطة على الحلقة، `n = (nx, ny)` هو العمودي الخارجي للشكل عند تلك النقطة (طول 1). الشدة:

```
dot  = −(nx + ny) / √2                       = n · L
I(n) = 0.06 + 0.54 · max(0, dot)^6 + 0.28 · max(0, −dot)^6
```

اللون دائمًا أبيض `rgb(255,255,255)`، والشفافية النهائية `α = I · coverage` حيث `coverage` تغطية الحلقة رأس البكسل.

### القيم المحسوبة والمنشورة (تحقّق حرفي في الاختبارات)
| الموضع | العمودي n | dot | I |
|---|---|---|---|
| الزاوية العلوية اليسرى | (−0.7071, −0.7071) | +1.0 | **0.6000** |
| الحافة العلوية المستقيمة | (0, −1) | +0.7071 | **0.1275** |
| الحافة اليسرى المستقيمة | (−1, 0) | +0.7071 | **0.1275** |
| الحافة السفلية المستقيمة | (0, +1) | −0.7071 | **0.0950** |
| الحافة اليمنى المستقيمة | (+1, 0) | −0.7071 | **0.0950** |
| الزاوية العلوية اليمنى | (+0.7071, −0.7071) | 0.0 | **0.0600** |
| الزاوية السفلية اليسرى | (−0.7071, +0.7071) | 0.0 | **0.0600** |
| الزاوية السفلية اليمنى | (+0.7071, +0.7071) | −1.0 | **0.3400** |

الحدّ `0.06` هو أرضية الحلقة على كامل المحيط: **لا توجد نقطة أغمق منها ولا نقطة أسطع من 0.60**.
الكود الحرفي للدالة:

```ts
export function intensity(nx: number, ny: number) {
  const dot = -(nx + ny) / Math.SQRT2;
  return .06 + .54 * Math.max(0, dot) ** 6 + .28 * Math.max(0, -dot) ** 6;
}
```

> الأس `6` هو كل الفرق بين «لمعة شعرية» و«إطار متوهج». كل تنقيص للأس (4 أو أقل) يوسّع اللمعة على الحواف
> المستقيمة فتظهر كإطار، وكل زيادة (10+) تجعلها نقطة واحدة في الزاوية تختفي على الشاشات الصغيرة.

---

## 2) هندسة الحلقة: المسافة الموقّعة والتغطية

الشكل مستطيل مستدير نصف قطره `r = min(radius, w/2, h/2)`. المسافة الموقّعة (سالبة بالداخل)،
وهي الصيغة المعتمدة:

```ts
const px=x-w/2, py=y-h/2, qx=Math.abs(px)-(w/2-r), qy=Math.abs(py)-(h/2-r);
const ox=Math.max(qx,0), oy=Math.max(qy,0), length=Math.hypot(ox,oy);
const distance=Math.min(Math.max(qx,qy),0)+length-r;
```

والعمودي الخارجي يُشتق من نفس الحساب (بلا مشتقات عددية، بلا ضجيج):

```ts
const nx=length>0 ? Math.sign(px)*ox/length : qx>qy ? Math.sign(px) : 0;
const ny=length>0 ? Math.sign(py)*oy/length : qx>qy ? 0 : Math.sign(py);
```

### السماكة والتغطية (anti-alias)
```
d   = distance / ‖M⁻ᵀ n‖            // المسافة في فضاء الشاشة بعد التحويل
aa  = 1 / dpr                        // عرض انتقال = بكسل جهاز واحد
coverage = clamp( 0, 1, 0.5 − (|d + 0.5| − 0.5) / aa )
```
النتيجة: الحلقة تمتد ``1px`` داخل الحافة و`0.5/dpr` خارجها ⇒ **خط 1px منطقي مركزي**،
والاختبار يثبت أن `alpha = 0` خارج الحزام `[−1−0.5/dpr , +0.5/dpr]`.

### الحساب الرأسمالي (الكثافة)
`dpr` = `devicePixelRatio`. مخزن الرسم `ceil(w·dpr·scale)` مع `−1e-4` لتفادي بكسل زائد من تقريب
المصفوفات (`120.00000001` بعد ربع دورة، وهي مشكلة حقيقية واجهناها).

---

## 3) التحويلات: الضوء لا يدور مع العنصر

نجمع **الجزء الخطي** من `transform` لكل سلسلة الآباء (DOM order)، مع `scale` و`rotate` المكتوبتين
كخصائص مستقلة، ونحوّل العمودي بالمصفوفة العكسية المنقولة:

```ts
const det=m[0]*m[3]-m[1]*m[2];
const sx=(m[3]*nx-m[1]*ny)/det, sy=(-m[2]*nx+m[0]*ny)/det;   // inverse transpose
const norm=Math.hypot(sx,sy);
const d=distance/norm;                                       // سماكة ثابتة على الشاشة
I = intensity(sx/norm, sy/norm);                             // الضوء ثابت على الشاشة
```

الآثار العملية المؤكدة بالاختبارات:
- `rotate(90°)` على كبسولة ⇒ شدة الحافة السفلية تبقى **0.095** (الضوء لم يدر مع العنصر).
- `scale(2,2)` + `dpr=3` ⇒ تغطية 1 عند `y=0.25` وتغطية 0 عند `y=0.75` (خط 1px شاشة، لا 2px).
- `scale(1.3,1.15)` ⇒ يُستخدم العمودي الحقيقي `(−1/1.3, −1/1.15)` بعد التطبيع، لا زاوية مزوّرة.
- RTL **لا يعنيه شيء**: لا يوجد أي `dir`-dependent logic؛ الرسم إحداثيات بكسل فقط.

---

## 4) الكود الحرفي كما هو في المشروع

### 4.1 نواة الرسم — `lib/specular-rim.ts`
```ts
/** Screen-space normal model selected by the user. No fill, shadow or blur.
 * Matrices contain only the linear part of the CSS transform, in DOM order. */
export type Linear = readonly [number, number, number, number];
export const IDENTITY: Linear = [1, 0, 0, 1];
export function multiply(a: Linear, b: Linear): Linear {
  return [a[0]*b[0]+a[2]*b[1], a[1]*b[0]+a[3]*b[1],
    a[0]*b[2]+a[2]*b[3], a[1]*b[2]+a[3]*b[3]];
}
export function intensity(nx: number, ny: number) {
  const dot = -(nx + ny) / Math.SQRT2;
  return .06 + .54 * Math.max(0, dot) ** 6 + .28 * Math.max(0, -dot) ** 6;
}
/** Signed distance and outward normal of a rounded rectangle. */
export function boundary(x: number, y: number, w: number, h: number, radius: number) {
  const r = Math.max(0, Math.min(radius, w/2, h/2));
  const px=x-w/2, py=y-h/2, qx=Math.abs(px)-(w/2-r), qy=Math.abs(py)-(h/2-r);
  const ox=Math.max(qx,0), oy=Math.max(qy,0), length=Math.hypot(ox,oy);
  const distance=Math.min(Math.max(qx,qy),0)+length-r;
  const nx=length>0 ? Math.sign(px)*ox/length : qx>qy ? Math.sign(px) : 0;
  const ny=length>0 ? Math.sign(py)*oy/length : qx>qy ? 0 : Math.sign(py);
  return {distance,nx,ny};
}
export function sampleRim(x:number,y:number,w:number,h:number,r:number,m:Linear=IDENTITY,dpr=1) {
  const {distance,nx,ny}=boundary(x,y,w,h,r);
  const det=m[0]*m[3]-m[1]*m[2];
  if(Math.abs(det)<1e-8)return {coverage:0,intensity:0};
  // Normals transform by inverse transpose: rotation never rotates the light.
  const sx=(m[3]*nx-m[1]*ny)/det, sy=(-m[2]*nx+m[0]*ny)/det;
  const norm=Math.hypot(sx,sy);
  if(!norm)return {coverage:0,intensity:0};
  const d=distance/norm, aa=1/dpr;
  const coverage=Math.max(0,Math.min(1,.5-(Math.abs(d+.5)-.5)/aa));
  return {coverage,intensity:intensity(sx/norm,sy/norm)};
}
export function rasterRim(w:number,h:number,r:number,m:Linear=IDENTITY,dpr=1) {
  // Higher local sampling for a scaled control keeps the *screen* stroke 1px.
  const scale=Math.max(Math.hypot(m[0],m[1]),Math.hypot(m[2],m[3]),.01);
  // CSS matrices are serialized with finite precision. Do not allocate a
  // spurious extra backing pixel for e.g. 120.00000001 after a quarter turn.
  const pw=Math.max(1,Math.ceil(w*dpr*scale-1e-4)), ph=Math.max(1,Math.ceil(h*dpr*scale-1e-4));
  const pixels=new Uint8ClampedArray(pw*ph*4);
  const det=Math.abs(m[0]*m[3]-m[1]*m[2]);
  if(det<1e-8)return {pixels,width:pw,height:ph};
  const inverseBound=Math.hypot(...m)/det;
  const band=(1+1/dpr)*inverseBound;
  const radius=Math.max(0,Math.min(r,w/2,h/2));
  // Only the boundary band is sampled; work scales with perimeter, not area.
  for(let row=0;row<ph;row++) {
    const y=(row+.5)*h/ph, dy=Math.max(radius-y,y-(h-radius),0);
    const outer=radius-Math.sqrt(Math.max(0,(radius+band)**2-dy*dy));
    const inner= Math.max(band,radius-Math.sqrt(Math.max(0,Math.max(0,radius-band)**2-dy*dy)));
    const full=y<band || y>h-band || dy>Math.max(0,radius-band);
    const left=Math.max(0,Math.floor(outer*pw/w));
    const leftEnd=Math.min(pw,Math.ceil(inner*pw/w));
    const right=Math.max(leftEnd,Math.floor((w-inner)*pw/w));
    const rightEnd=Math.min(pw,Math.ceil((w-outer)*pw/w));
    for(let col=full?0:left;col<(full?pw:rightEnd);col++) {
      if(!full&&col>=leftEnd&&col<right){col=right-1;continue;}
      const s=sampleRim((col+.5)*w/pw,y,w,h,radius,m,dpr);
      if(!s.coverage)continue;
      const at=(row*pw+col)*4;
      pixels[at]=pixels[at+1]=pixels[at+2]=255;
      pixels[at+3]=Math.round(255*s.coverage*s.intensity);
    }
  }
  return {pixels,width:pw,height:ph};
}
```

### 4.2 الحاقن والمراقب — `app/rim.ts`
```ts
import { IDENTITY, multiply, rasterRim, type Linear } from '../lib/specular-rim';

// Explicit opt-in: never a card, menu plate, list, QR, camera or chat header.
const TARGET='.lg-button,.lg-tab-bar-glass,.lg-tab-lens,.support-title,.chat-peer,.glass.cap,.glass.circle,.lg-glass.inp,.support-count,.history-badges span,.seg [aria-selected=true],.mini .on,.tab[aria-selected=true],.lf-bx,.lf-thumb';
type Owner={canvas:HTMLCanvasElement;key:string};
function angle(value:string) {
  const n=parseFloat(value)||0;
  return value.endsWith('turn')?n*2*Math.PI:value.endsWith('rad')?n:n*Math.PI/180;
}
function linear(element:HTMLElement):Linear {
  let result:Linear=IDENTITY;
  for(let node:HTMLElement|null=element;node;node=node.parentElement){
    const style=getComputedStyle(node), transform=new DOMMatrix(style.transform==='none'?undefined:style.transform);
    const values=style.scale && style.scale!=='none'?style.scale.split(/\s+/).map(Number):[1];
    const rotation=angle(style.rotate||'0'),c=Math.cos(rotation),s=Math.sin(rotation);
    const local=multiply([c,s,-s,c],multiply([values[0],0,0,values[1]??values[0]],[transform.a,transform.b,transform.c,transform.d]));
    result=multiply(local,result);
  }
  return result;
}
export function observeRims() {
  const owners=new Map<HTMLElement,Owner>();
  let stopped=false, animationFrame=0;
  function draw(element:HTMLElement,owner:Owner) {
    if(!element.isConnected || !element.getClientRects().length)return;
    const style=getComputedStyle(element);
    const w=parseFloat(style.width)||element.offsetWidth,h=parseFloat(style.height)||element.offsetHeight;
    if(w<=0||h<=0)return;
    const radius=style.borderTopLeftRadius;
    const r=Math.min(w/2,h/2,radius.endsWith('%')?parseFloat(radius)*Math.min(w,h)/100:parseFloat(radius)||0);
    const m=linear(element),dpr=devicePixelRatio||1;
    // Position/translation/scroll and theme do NOT invalidate the raster.
    const key=[w,h,r,dpr,...m].map(n=>n.toFixed(5)).join('|');
    if(key===owner.key)return;
    const frame=rasterRim(w,h,r,m,dpr);
    owner.canvas.width=frame.width;owner.canvas.height=frame.height;
    const context=owner.canvas.getContext('2d');
    if(!context)return;
    context.putImageData(new ImageData(frame.pixels,frame.width,frame.height),0,0);
    owner.key=key;
  }
  function refresh() { if(!stopped)owners.forEach((owner,element)=>draw(element,owner)); }
  const resize=new ResizeObserver(entries=>{
    for(const entry of entries){const element=entry.target as HTMLElement,owner=owners.get(element);if(owner)draw(element,owner);}
  });
  function discover() {
    for(const [element,owner] of owners)if(!element.isConnected||!element.matches(TARGET)){
      resize.unobserve(element);owner.canvas.remove();element.removeAttribute('data-qf-rim');owners.delete(element);
    }
    document.querySelectorAll<HTMLElement>(TARGET).forEach(element=>{
      const existing=owners.get(element);
      if(existing){if(existing.canvas.parentElement!==element)element.append(existing.canvas);return;}
      const canvas=document.createElement('canvas');canvas.className='qf-specular-rim';canvas.setAttribute('aria-hidden','true');
      element.setAttribute('data-qf-rim',element.matches('.lg-tab-lens,.lg-segmented-thumb,.seg [aria-selected=true],.mini .on')?'nested':'single');
      element.append(canvas);const owner={canvas,key:''};owners.set(element,owner);resize.observe(element);draw(element,owner);
    });
  }
  // JS springs mutate inline styles. Draw in the mutation microtask, before the
  // browser presents that frame, not in a one-frame-late RAF. Our canvas writes
  // are ignored, so they cannot feed an observer loop.
  const mutation=new MutationObserver(records=>{
    if(stopped)return;
    let structural=false;const dirty=new Set<HTMLElement>();
    for(const record of records){
      const target=record.target;
      if(target instanceof HTMLCanvasElement)continue;
      if(record.type==='childList'){
        if([...record.addedNodes,...record.removedNodes].some(n=>!(n instanceof HTMLCanvasElement)))structural=true;
      }else if(target instanceof HTMLElement){
        if(record.attributeName==='class'||record.attributeName==='aria-selected')structural=true;
        for(const element of owners.keys())if(element===target||target.contains(element))dirty.add(element);
      }
    }
    if(structural)discover();
    for(const element of dirty){const owner=owners.get(element);if(owner)draw(element,owner);}
  });
  mutation.observe(document.body,{subtree:true,childList:true,attributes:true,attributeFilter:['style','class','aria-selected','hidden','dir']});
  // CSS transitions/animations do not mutate style attributes every frame.
  const animated=new Set<HTMLElement>();
  function animate() {
    animationFrame=0;if(stopped)return;
    let active=false;
    for(const [element,owner] of owners){
      let moving=false;
      for(let node:HTMLElement|null=element;node;node=node.parentElement){
        if(node.getAnimations().some(a=>a.playState==='running')){moving=true;break;}
      }
      if(moving||animated.has(element))draw(element,owner);
      if(moving){animated.add(element);active=true;}else animated.delete(element);
    }
    if(active)animationFrame=requestAnimationFrame(animate);
  }
  function wake(){if(!animationFrame)animationFrame=requestAnimationFrame(animate);}
  document.addEventListener('transitionrun',wake,true);document.addEventListener('animationstart',wake,true);
  for(const name of ['transitionend','transitioncancel','animationend','animationcancel'])document.addEventListener(name,refresh,true);
  addEventListener('resize',refresh);document.fonts?.ready.then(()=>{if(!stopped){discover();refresh();}});
  discover();
  return ()=>{
    stopped=true;cancelAnimationFrame(animationFrame);resize.disconnect();mutation.disconnect();
    document.removeEventListener('transitionrun',wake,true);document.removeEventListener('animationstart',wake,true);removeEventListener('resize',refresh);
    for(const name of ['transitionend','transitioncancel','animationend','animationcancel'])document.removeEventListener(name,refresh,true);
    owners.forEach((owner,element)=>{owner.canvas.remove();element.removeAttribute('data-qf-rim');});owners.clear();
  };
}
```

### 4.3 طبقة العرض — CSS (حرفيًا من `app/liquid-controls.css`)
```css
/* One edge-only canvas, not a second glass layer or a pseudo-element override.
   Native Glisse material/press highlights and optical label refraction remain. */
.lg-glass { background-image: none !important; --lg-edge: transparent; }
.lg-menu-surface { --lg-surface-edge: transparent; }
.lg-glass[data-qf-rim]:not(.lg-tab-lens) { box-shadow: 0 1px 3px var(--lg-drop); }
.support-count,.history-badges span { position: relative; }
[data-qf-rim] > .qf-specular-rim {
  display: block; position: absolute; inset: 0; width: 100%; height: 100%;
  border: 0; padding: 0; margin: 0; border-radius: 0;
  pointer-events: none; z-index: 3; background: none;
  opacity: calc(clamp(0,var(--rim,1),1) * var(--qf-rim-layer,1) * var(--qf-rim-accessibility,1));
}
[data-qf-rim="nested"] > .qf-specular-rim { --qf-rim-layer: .85; }
@media (prefers-reduced-transparency: reduce) {
  :root { --qf-rim-accessibility: .5; }
  .glass[data-qf-rim] { background: var(--solid); -webkit-backdrop-filter: none; backdrop-filter: none; }
  .glass.tinted[data-qf-rim] { background: var(--tint); color: var(--on-accent); }
}
```

ملاحظة مهمة: الـcanvas **لا يحتاج** `border-radius` ولا `overflow: hidden` — الاستدارة كلها في قناة
الشفافية المحسوبة؛ أي مستطيل شفاف حول الحلقة لا يُرى.

### 4.4 منع حافة ثانية من المكتبة
المكتبة (Glisse) كانت ترسم حافتها الخاصة. في `scripts/patch-glisse.mjs`:

```js
// QRFerry: physical rim owns this edge; do not raster a second native rim.
if (style.getPropertyValue("--qf-specular-rim").trim() === "physical") return;
```
وهذا يمنع أشهر عيب بصري: حلقتان بسمكتين مختلفتين على نفس الحافة.

---

## 5) نظام الملكية والتحديث (هذا ما يجعل التأثير «حيًّا»)

1. **canvas لكل عنصر** لا pseudo-element: `<canvas class="qf-specular-rim" aria-hidden="true">`
   يُضاف كآخر ابن، ويُمنح العنصر `data-qf-rim="single"` أو `"nested"`.
2. **قائمة opt-in صريحة** (`TARGET`) — لا `*` ولا `[class*=glass]`:
   ```css
   .lg-button,.lg-tab-bar-glass,.lg-tab-lens,.support-title,.chat-peer,.glass.cap,.glass.circle,
   .lg-glass.inp,.support-count,.history-badges span,.seg [aria-selected=true],.mini .on,
   .tab[aria-selected=true],.lf-bx,.lf-thumb
   ```
3. **الحاوية يجب أن تكون `position: relative`**؛ وإلا ترسم الـcanvas في المكان الخطأ.
   في المشروع أُضيف صراحة: `.support-count,.history-badges span{position:relative}`.
4. **إبطال الرسم بمفتاح**: `key = [w,h,r,dpr,...matrix].map(toFixed(5))` ⇒ التمرير وتغيّر الثيم
   وحركة العنصر بلا تغيير هندسة **لا تُعيد الرسم**.
5. **مراقبات**: `ResizeObserver` للحجم، `MutationObserver` (childList/class/aria-selected/style/hidden/dir)
   للبنية والأنماط، وتتبّع `getAnimations()` للانتقالات التي لا تكتب `style` كل إطار.
6. **الرسم في microtask** عند تغيّر `style` (نوابض JS) — لا في `requestAnimationFrame` متأخر بإطار.
   وكتابات الـcanvas نفسها مستثناة من المراقب ⇒ لا حلقة تغذية راجعة.
7. **تنظيف كامل** عند فكّ التركيب: إزالة كل canvas وكل `data-qf-rim` وفصل كل المراقبات.

### لماذا لا يكفي `::after` بالتدرّج؟
- لا يعرف العمودي الحقيقي عند الهندسة الملتوية/المقاسة ⇒ قيم خاطئة على `scale` غير المتناسب.
- الحلقة تحتاج تعديل العنصر نفسه؛ أي `::after` موجود في المشروع يعني صراعًا.
- لا يمكن إبطال الرسم انتقائيًا (كل تغيير في الحجم يُعيد تدرّجًا كاملًا في المتصفح).

---

## 6) الحالات وإمكانية الوصول والشدّة

| الحالة | القيمة | المصدر |
|---|---|---|
| الشدّة العامة | `--rim` من 0 إلى 1 (افتراضي 1) | `opacity: calc(clamp(0,var(--rim,1),1) × …)` |
| عنصر متداخل (عدسة داخل شريط) | × **0.85** | `[data-qf-rim="nested"]` |
| `prefers-reduced-transparency: reduce` | × **0.5** + الزجاج يصبح `--solid` بلا `backdrop-filter` | كتلة الوسائط |
| مُعطَّل (`:disabled`) | الحلقة تبقى كما هي | الحافة ليست حالة تفاعل |
| عنصر ملوّن (tinted) | نفس الحلقة فوق التعبئة | `data-qf-rim` مستقل عن اللون |
| عنصر مقصوص (segmented) | تُخفى الحلقات | `.lf-seg [data-qf-rim]{display:none}` |

قاعدة ذهبية: الحلقة **بيضاء فقط**، ولا تحمل لون العنصر ولا ظله، ولا تتغير مع الثيم.

---

## 7) ما يُفسد التأثير (أعراض ← سبب جذري)

| العَرَض | السبب |
|---|---|
| إطار كامل واضح | أس `k` منخفض، أو محطات مئوية بدل قيمة فيزيائية |
| خط فاصل عند الزوايا | حلقة `::after` لا تتبع نصف القطر الفعلي (`border-radius: inherit` مع `overflow` مختلف) |
| لمعة أكبر على الكبسولات العريضة | محطات بالنسبة المئوية |
| الحلقة تختفي عند التكبير | سماكة محلية بدل سماكة شاشة (بلا `scale`/`dpr` في الحساب) |
| وميض عند الحركة | رسم في RAF متأخر + بلا مفتاح إبطال |
| حلقتان | عدم تعطيل حافة المكتبة |
| الحلقة تظهر داخل العنصر | `mask`/`border` بدل حقل مسافة؛ أو `coverage` بلا `d` |
| تشوّه على الشاشات 3× | بلا `dpr` في مخزن الرسم، أو بكسل زائد من تقريب المصفوفة |
| اختفاء عند RTL | منطق `dir` أو `inset-inline` داخل الرسم (لا يوجد؛ الرسم بكسل خام) |
| لمعة على البطاقات والقوائم | بلا قائمة opt-in صريحة |

---

## 8) الاختبارات (هي جزء من المواصفة، لا رفاهية)

### 8.1 اختبارات وحدة عددية — `tests/specular-rim.test.ts`
```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import {intensity, sampleRim, rasterRim, boundary, type Linear} from '../lib/specular-rim';
const close=(a:number,b:number,tolerance=1e-10)=>assert.ok(Math.abs(a-b)<tolerance,`${a} != ${b}`);
test('physical rim reference intensities, including straight edges',()=>{
 const n=1/Math.SQRT2;close(intensity(-n,-n),.6);close(intensity(n,n),.34);
 close(intensity(0,-1),.1275);close(intensity(0,1),.095);close(intensity(n,-n),.06);
});
for(const [w,h,r] of [[350,60,30],[44,44,22],[36,36,18]])for(const dpr of [1,2,3]){
 test(`edge-only 1px ring ${w}x${h} at DPR${dpr}`,()=>{
  const frame=rasterRim(w,h,r,undefined,dpr);let count=0;
  for(let row=0;row<frame.height;row++)for(let col=0;col<frame.width;col++){
   const at=(row*frame.width+col)*4,alpha=frame.pixels[at+3];
   const x=(col+.5)*w/frame.width,y=(row+.5)*h/frame.height;
   const d=boundary(x,y,w,h,r).distance;
   if(d < -1-.5/dpr || d > .5/dpr)assert.equal(alpha,0,'Outside 1px band plus pixel AA');
   if(alpha){count++;assert.equal(frame.pixels[at],255);assert.equal(frame.pixels[at+1],255);assert.equal(frame.pixels[at+2],255);}
   // Also catches any missing pixel accidentally skipped by the perimeter optimization.
   const reference=sampleRim(x,y,w,h,r,undefined,dpr);
   assert.equal(alpha,Math.round(255*reference.coverage*reference.intensity));
  }
  assert.ok(count>100);assert.equal(sampleRim(w/2,h/2,w,h,r).coverage,0);
 });
}
test('rotation keeps light screen-fixed; scaled stroke stays one screen pixel',()=>{
 const turn:Linear=[0,1,-1,0];close(sampleRim(175,.5,350,60,30,turn).intensity,.095);
 const scale:Linear=[2,0,0,2];close(sampleRim(175,.25,350,60,30,scale,3).coverage,1);
 close(sampleRim(175,.75,350,60,30,scale,3).coverage,0);
 const rotate45:Linear=[Math.SQRT1_2,Math.SQRT1_2,-Math.SQRT1_2,Math.SQRT1_2];
 close(sampleRim(.5,30,350,60,30,rotate45).intensity,.6);
});
test('nonuniform scale uses inverse-transpose normals, not rotated local light',()=>{
 const m:Linear=[1.3,0,0,1.15];const d=sampleRim(8.95,8.95,60,60,30,m,3);
 const nx=-1/1.3,ny=-1/1.15,n=Math.hypot(nx,ny);close(d.intensity,intensity(nx/n,ny/n));
});
```

### 8.2 تدقيق المتصفح — `scripts/design-rim-audit.mjs` (مختصر)
- «اختبار الأحمر»: يُستبدل الأبيض بأحمر ⇒ يُقاس `interiorMax` و`exteriorMax` و`greenMax` و`blueMax`
  ويجب أن تكون **كلها صفرًا** (لا تسرّب داخل ولا خارج، ولا لون آخر).
- تُقاس الزاوية العلوية اليسرى والسفلية اليمنى من اللقطة نفسها وتُقارن بـ`0.60` و`0.34`.
- تكرار كامل على `deviceScaleFactor` = 1 و2 و3، وعلى شكلين: دائرة (44) وكبسولة عريضة.
- تُفحص إمكانية الوصول عبر CDP: `Emulation.setEmulatedMedia{prefers-reduced-transparency: reduce}`
  ⇒ الزجاج يصبح صلبًا، والحلقة عند 0.5.

### 8.3 معايير قبول نهائية
1. الحافة 1px شاشة، بيضاء، بلا أي أثر داخل العنصر (اختبار الأحمر = صفر).
2. `0.60 / 0.34 / 0.1275 / 0.095 / 0.06` عند المواضع الثمانية أعلاه ±0.01.
3. نفس البصمة على 44px و36px و350×60 (الشدّة عند الزاوية ثابتة بالبكسل لا بالنسبة).
4. أثناء الضغط والتمرير والتحوّل: الشكل ثابت، ولا إعادة رسم بلا سبب هندسي.
5. `--rim = 0` يطفئ الحلقة تمامًا دون أي أثر متبقٍّ.

---

## 9) خطوات التطبيق على مشروع آخر (بالترتيب)

1. انسخ `lib/specular-rim.ts` كما هو (لا تعدّل ثوابته: 0.06/0.54/0.28/6).
2. انسخ `app/rim.ts` واستبدل `TARGET` بعناصر مشروعك الزجاجية **بالاسم** (كبسولات، أزرار، دوائر).
3. أضف قواعد CSS الثلاث: `[data-qf-rim] > .qf-specular-rim` + `.nested` + كتلة تقليل الشفافية.
4. نادِ `observeRims()` مرة واحدة في جذر التطبيق، وأرجِع دالة التنظيف.
5. تأكد أن كل عنصر مستهدف `position: relative` وله نصف قطر حقيقي.
6. شغّل اختبارات القيم أولًا، ثم «اختبار الأحمر» في المتصفح، ثم لقطات 1×/2×/3×.
7. إن كانت مكتبتك ترسم حافة أصلية، عطّلها لعناصرك — حلقة واحدة فقط لكل حافة.

## 10) نموذج التقرير المطلوب عند التسليم
```
البيئة: (React/TS + CSS | WebView | غير ذلك)
القيم المقاسة: TL …, BR …, علوي مستقيم …, سفلي مستقيم …
اختبار الأحمر: interiorMax=0, exteriorMax=0, greenMax=0, blueMax=0
الكثافات: 1× / 2× / 3× (لقطات مرفقة)
الحركة: بلا إعادة رسم عند التمرير (نعم/لا) — السبب
الانحرافات عن المواصفة: (لا شيء) أو (البند + السبب + القياس)
```
