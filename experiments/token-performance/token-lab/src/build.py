from pathlib import Path
base=Path(__file__).resolve().parent
def read(name):
    return (base/name).read_text('utf-8')
html=read('page.html')
for k,v in (('/*__MODEL__*/',read('model.js')),('/*__UI__*/',read('ui.js'))):
    assert html.count(k)==1 and '</script' not in v.lower()
    html=html.replace(k,v)
(base.parent/'Arcana-Token-Lab.html').write_text(html, encoding='utf-8')
