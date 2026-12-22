"""Validate release jars contain the mod and bridges, with no user resource pack."""
import argparse, json, re, zipfile
from pathlib import Path

DEFAULT_BRIDGES='windows-x64,windows-arm64,linux-x64,linux-arm64,macos-x64,macos-arm64,android-arm64,ios-arm64'

def verify(path, version=None, platforms=None, expect_bundled=False):
    platforms=platforms or DEFAULT_BRIDGES.split(',')
    required=['NativeApiSession','NativeContentDriver','NativeContentSnapshot','NativeDisplayHelper','NativeMatrixApplier',
              'NativeVehicleDriver','NativeSnapshot','NativeHost','NativeScriptManager']
    forbidden=[b'wr2a03',b'jslcd_',b'yanyang-jslcd-pack',b'wr2-a03','若益宛'.encode(), '鸿雷行书'.encode(),b'Sans Lao']
    with zipfile.ZipFile(path) as jar:
        names=jar.namelist(); assert jar.testzip() is None,path
        for name in names:
            assert not any(token in name.encode().lower() for token in forbidden),(path,name)
            if name.endswith(('.class','.json','.js','.md','.txt')):
                data=jar.read(name).lower()
                assert not any(token.lower() in data for token in forbidden),(path,name)
        for name in required: assert 'com/lx862/jcm/nativeapi/'+name+'.class' in names,(path,name)
        bridges=[name for name in names if name.startswith('assets/jcm/natives/') and name.endswith(('.dll','.so','.dylib'))]
        assert len(bridges)==len(platforms),(path,bridges,platforms)
        assert {name.split('/')[3] for name in bridges}==set(platforms),(path,bridges,platforms)
        # Direct .cpp script compilation bundles the SDK headers under
        # assets/jcm/native_include/ on purpose (CppScriptCompiler extracts
        # them for -I); every other .cpp/.hpp/.so/.dll/.dylib under assets/
        # is a leaked user resource-pack file and stays forbidden.
        SDK_HEADERS_PREFIX = 'assets/jcm/native_include/'
        assert not any(name.startswith('assets/') and name.endswith(('.cpp','.hpp','.so','.dll','.dylib')) and name not in bridges and not name.startswith(SDK_HEADERS_PREFIX) for name in names)
        config=json.loads(jar.read('mtrscripting.mixins.json'))
        for mixin in ['GraphicsHolderMatrixMixin','GlStateTrackerAccessor','RenderEyeCandyMixin','RenderLiftsMixin','RenderVehiclesMixin']:
            assert 'mtrscripting.'+mixin in config['client'],(path,mixin)
            assert 'com/lx862/jcm/mixin/mtrscripting/'+mixin+'.class' in names,(path,mixin)
        data=jar.read('com/lx862/mtrscripting/mod/impl/mtr/vehicle/VehicleWrapper$Stop$RouteInterchange.class')
        assert b'getTransportMode' in data and b'org/mtr/core/data/TransportMode' in data
        bundled=0
        TC_PREFIX='assets/jcm/native_toolchain/'
        if expect_bundled:
            assert TC_PREFIX+'manifest.json' in names,(path,'missing bundled toolchain manifest')
            manifest=json.loads(jar.read(TC_PREFIX+'manifest.json'))
            bundles=manifest.get('bundles',{})
            for os_name in ('windows','linux','macos'):
                assert any(key.startswith(os_name+'-') for key in bundles),(path,os_name,bundles)
            for key,entry in bundles.items():
                assert entry.get('compiler'),(path,key,entry)
                archive=TC_PREFIX+entry.get('archive',key+'.zip')
                assert archive in names,(path,key,archive)
                assert jar.getinfo(archive).file_size>1000000,(path,key,'suspiciously small toolchain archive')
            bundled=len(bundles)
            assert not any(name.startswith(TC_PREFIX) and not name.endswith('/') and name!=TC_PREFIX+'manifest.json' and not name.endswith('.zip') for name in names),(path,'unexpected raw file under bundled toolchain dir')
        metadata=json.loads(jar.read('build_metadata.json'))
        if version: assert metadata['version']==version,(path,metadata)
        assert re.fullmatch(r'1\.(17\.1|18\.2|19\.2|19\.4|20\.1|20\.4)',metadata['minecraftVersion']),metadata
    return {'jar':path.name,'version':metadata['version'],'minecraft':metadata['minecraftVersion'],'bridges':len(platforms),'bundled_toolchains':bundled,'resource_pack_scan':'passed'}

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('paths',nargs='+',type=Path);parser.add_argument('--version');parser.add_argument('--bridges',default=DEFAULT_BRIDGES,help='comma-separated platform list the jars must bundle (default: all eight)');parser.add_argument('--expect-bundled-toolchains',action='store_true',help='require assets/jcm/native_toolchain/ with Windows, Linux and macOS GCC archives');args=parser.parse_args()
    platforms=[p.strip() for p in args.bridges.split(',') if p.strip()]
    print(json.dumps([verify(path,args.version,platforms,args.expect_bundled_toolchains) for path in args.paths],indent=2))
