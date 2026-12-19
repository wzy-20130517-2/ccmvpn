import importlib.util, pathlib, sys, xml.etree.ElementTree as ET, zipfile
p=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(pathlib.Path.home()/'ccmvpn-field'/'parse'))
try: import javalang
except Exception as e: raise SystemExit(f'Java parser unavailable: {e}')
files=list((p/'app/src/main/java').rglob('*.java'))
for f in files:
 javalang.parse.parse(f.read_text()); print('Java OK',f.relative_to(p))
manifest=ET.parse(p/'app/src/main/AndroidManifest.xml').getroot();ns='{http://schemas.android.com/apk/res/android}'
assert manifest.find('application').get(ns+'label')=='@string/app_name'
svc=manifest.find('application/service');assert svc is not None and svc.get(ns+'permission')=='android.permission.BIND_VPN_SERVICE'
service=(p/'app/src/main/java/com/ccm/vpn/next/CcmVpnService.java').read_text();assert 'builder.addDisallowedApplication(getPackageName())' in service
assert 'builder.addRoute("0.0.0.0", 0)' in service and 'addAllowedApplication(pkg)' in service and "udp: 'tcp'" in service
socks=(p/'app/src/main/java/com/ccm/vpn/next/Socks5.java').read_text();assert 'readFully(in, len + 2)' not in socks and 'InetAddress.getByAddress(readFully(in, 16))' in socks
server=(p/'app/src/main/java/com/ccm/vpn/next/LocalSocksServer.java').read_text();assert 'relay(c, up)' in server and 'byte[] all =' not in server
assert javalang.parse.parse((p/'app/src/test/java/com/ccm/vpn/next/Socks5Test.java').read_text())
print('Manifest, global/per-app selection, DNS, SOCKS request flow OK')
