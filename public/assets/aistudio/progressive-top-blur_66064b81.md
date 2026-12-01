# التدرّج العلوي الاحترافي (Progressive Top Blur) — ملف تسليم

كود مستخرج حرفيًا من تطبيق QRFerry (عامل ومُختبر على أجهزة Android WebView ومتصفحات حديثة).
الوظيفة: حافّة عليا غير تفاعلية تُذيب المحتوى تحت الكبسولات بثلاث طبقات بصرية (لا لوحة معتمة، ولا تكرار للمحتوى، ولا اعتراض للمس).

## 1) المبدأ في ثلاث نقاط
1. الطبقة `position:fixed` بعرض الشاشة وارتفاع `--qf-top + 88px`، `z-index` **أقل** من الكبسولات، `pointer-events:none`.
2. عند دعم `backdrop-filter` + `mask-image`: تُرسم **مروران** بتدرّج شفافية مختلف (6px ثم 22px) ليقترب الناتج من نصف قطر متصل بدل حدود حادة.
3. عند عدم الدعم أو عند `prefers-reduced-transparency:reduce`: تتحول الطبقة إلى تدرّج لوني بسيط من لون خلفية التطبيق إلى الشفاف.

## 2) الكود الحرفي — المكوّن (React/TSX)
```tsx
/** Two masked blur radii plus the sharp scene approximate a continuous radius field. No opaque
 * toolbar plate, scene duplication, event interception, or animated filter. */
export function ProgressiveBlur({ edge = "top" }: { edge?: "top" | "bottom" }) {
  return <div className={`progressive-blur progressive-blur-${edge}`} aria-hidden="true">
    {[6, 22].map(radius => <i key={radius} />)}
  </div>;
}
```

## 3) الكود الحرفي — CSS
```css
:root { --qf-top: max(14px, env(safe-area-inset-top)); }

/* No blanket background on any header. This independent non-interactive edge
 * blends continuously into the document; each mask has a different radius. */
.progressive-blur {
  position: fixed; inset-inline: 0; top: 0;
  height: calc(var(--qf-top) + 88px); z-index: 18; pointer-events: none;
  --qf-fade: to bottom;
  background: linear-gradient(var(--qf-fade), var(--bg), transparent);
}
.progressive-blur-bottom {
  top: auto; bottom: 0; height: calc(108px + env(safe-area-inset-bottom));
  --qf-fade: to top;
}
.progressive-blur i { display: none; position: absolute; inset: 0; }
@supports ((backdrop-filter: blur(2px)) or (-webkit-backdrop-filter: blur(2px))) {
  @supports ((mask-image: linear-gradient(black, transparent)) or (-webkit-mask-image: linear-gradient(black, transparent))) {
    .progressive-blur { background: none; }
    .progressive-blur i {
      display: block; --qf-blur: 6px; --qf-from: 25%; --qf-to: 100%;
      -webkit-backdrop-filter: blur(var(--qf-blur)) saturate(1.15);
      backdrop-filter: blur(var(--qf-blur)) saturate(1.15);
      -webkit-mask-image: linear-gradient(var(--qf-fade), black 0%, black var(--qf-from), transparent var(--qf-to));
      mask-image: linear-gradient(var(--qf-fade), black 0%, black var(--qf-from), transparent var(--qf-to));
    }
    /* Bound the strong pass to its nonzero mask region. Two passes avoid
       recursive multi-backdrop cost measured with five on software WebKit. */
    .progressive-blur i:nth-child(2) { height: 70%; bottom: auto; --qf-blur: 22px; --qf-from: 0%; --qf-to: 100%; }
    .progressive-blur-bottom i:nth-child(2) { top: auto; bottom: 0; }
  }
}
@media (prefers-reduced-transparency: reduce) {
  .progressive-blur { background: linear-gradient(var(--qf-fade), var(--bg) 25%, transparent); }
  .progressive-blur i { display: none; -webkit-backdrop-filter: none; backdrop-filter: none; }
}
```

## 4) بدون React (HTML/JS خام)
ضع هذا العنصر مرة واحدة **في جذر الصفحة** (لا داخل البطاقة ولا داخل الحاوية المتحركة):
```html
<div class="progressive-blur progressive-blur-top" aria-hidden="true"><i></i><i></i></div>
```
لا يحتاج أي JavaScript إطلاقًا. يكفيه الـCSS أعلاه.

## 5) التوكنات التي تُربط بهوية المشروع (لا تُنسخ أسماؤها كقيم ثابتة)
| التوكن عندي | معناه | اربطه عندك بـ |
|---|---|---|
| `--bg` | لون خلفية التطبيق الكامل | توكن الخلفية عندك (مثال `--background`) |
| `--qf-top` | مسافة أعلى الشاشة قبل الكبسولات | نفس المسافة المستخدمة لشريط الكبسولات |
| `--qf-fade` | اتجاه التدرّج | `to bottom` للعلوي و`to top` للسفلي |
| `z-index: 18` | طبقة التدرّج | أي رقم **أقل** من طبقة الكبسولات عندك |
| الارتفاع `+88px` | طول الذوبان تحت الكبسولات | احتفظ به أو كبّره إذا كان الكبسولات أعلى |

## 6) ترتيب الطبقات (شرط لا يُخالف)
```
الكبسولة/الهيدر      z-index أعلى   ← تستقبل اللمس (pointer-events: auto)
طبقة التدرّج         z-index أقل    ← pointer-events: none  (تحت الكبسولات تمامًا)
المحتوى/القائمة      z-index أدنى
خلفية الصفحة         --bg
```

## 7) قائمة تحقق قبل التسليم
- [ ] الطبقة موجودة في **كل** صفحة فيها كبسولات علوية، ومرة واحدة فقط لكل صفحة (لا تكرار).
- [ ] التمرير يعمل: الطبقة لا تعترض اللمس ولا النقر إطلاقًا.
- [ ] الكبسولات لم تتغير: نفس الأحجام والمسافات والألوان والحواف وz-index.
- [ ] لا `transform` / `filter` / `overflow:hidden` على أي أب للطبقة (يُفسد `position:fixed`).
- [ ] `inset-inline: 0` تعمل يمينًا ويسارًا في RTL.
- [ ] أُزيلت أي خلفية صلبة كانت على الهيدر (وإلا ظهر خط فاصل بدل الذوبان).
- [ ] لقطة شاشة قبل/بعد + لقطة أثناء التمرير + لقطة في الوضع الداكن والفاتح.
- [ ] تجربة على هاتف حقيقي: Safari (iOS) وChrome (Android) — الطبقة تعمل فيهما.

## 8) ممنوع تمامًا
- تعديل تصميم الكبسولات أو الصفحات أو الألوان أو المسافات أو ترتيب العناصر.
- إضافة طبقة بلون معتم (`background: #000`) بدل الـblur عند الدعم.
- تكرار الطبقة داخل كل عنصر بدل جذر الصفحة، أو إضافة `animation` على الـfilter.
- لمس أي منطق تطبيق أو حالة أو مسار تنقل؛ التغيير بصري بالكامل.
