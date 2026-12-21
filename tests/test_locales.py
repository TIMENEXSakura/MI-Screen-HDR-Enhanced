"""Ensure all manager messages have matching translations and format arguments."""
from pathlib import Path
from xml.etree import ElementTree as ET
import re

root = Path(__file__).resolve().parents[1]
def messages(suffix):
    result = {}
    for file in (root/'res'/('values'+suffix)).glob('*.xml'):
        for item in ET.parse(file).findall('string'):
            name = item.attrib['name']
            assert name not in result and item.text, name
            result[name] = item.text
    return result

en, zh = messages(''), messages('-zh')
assert en.keys() == zh.keys(), en.keys() ^ zh.keys()
assert en['app_name'] == 'MI Capture Plus' and zh['app_name'] == '小米截录增强'
for name, text in en.items():
    assert not re.search('[一-龥]', text), (name, text)
    fmt = r'%(?:\d+\$)?(?:\.\d+)?[sdf%]'
    assert sorted(re.findall(fmt, text)) == sorted(re.findall(fmt, zh[name])), name
for file in (root/'src').rglob('*.kt'):
    keys = set(re.findall(r'\bR\.string\.(\w+)', file.read_text()))
    assert keys <= en.keys(), (file, keys - en.keys())
locales = ET.parse(root/'res/xml/locales_config.xml')
assert {item.attrib['{http://schemas.android.com/apk/res/android}name'] for item in locales.findall('locale')} == {'zh-CN','en'}
print(f'PASS {len(en)} English and Chinese manager strings, format arguments and Android locale config')
