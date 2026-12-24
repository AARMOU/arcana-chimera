from pathlib import Path
import json
root=Path(__file__).resolve().parents[1]
read=lambda n:(root/n).read_text(encoding='utf-8')
html=read("src/page.html")
for k,n in [('/*MODEL*/','src/menu.js'),('/*DRIVER*/','src/driver.js'),
            ('/*FIXTURES*/null','results/fixtures.json'),('/*STATS*/null','results/measurements.json')]:
    value=read(n)
    if n.endswith('.json'): json.loads(value)
    assert html.count(k)==1 and '</script' not in value.lower()
    html=html.replace(k,value)
(root/'Arcana-Clue-Lab.html').write_text(html,encoding='utf-8')
