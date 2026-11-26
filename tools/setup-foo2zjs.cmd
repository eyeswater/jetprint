@echo off
REM ============================================================
REM  在本机编译 foo2zjs，产出 ZJS 参考流，供 :tools:zjsCompare 比对
REM  依赖：MinGW gcc（本机 <MINGW>/bin\gcc.exe）
REM ============================================================
setlocal
set GCC=<MINGW>/bin\gcc.exe
set FOO=third_party\foo2zjs
set ART=logs\artifacts

if not exist "%FOO%" (
  echo 先克隆 foo2zjs: git clone https://github.com/OpenPrinting/foo2zjs.git third_party\foo2zjs
  exit /b 1
)
if not exist "%ART%" mkdir "%ART%"

echo [1/3] 编译 foo2zjs.exe ...
pushd "%FOO%"
"%GCC%" -O2 -w -o foo2zjs.exe foo2zjs.c jbig.c jbig_ar.c || goto :fail
echo [2/3] 生成测试 PBM ...
popd

python -c "w,h=1020,660;rb=(w+7)//8;rows=[];exec('for y in range(h):\n row=bytearray(rb)\n if y%%40<2:\n  for i in range(rb): row[i]=0xFF\n elif 200<y<260:\n  for x in range(100,500,8): row[x//8]|=0x80>>(x%%8)\n rows.append(bytes(row))');open(r'%ART%\zjs-test.pbm','wb').write(b'P4\n%%d %%d\n'%%(w,h)+b''.join(rows))"

echo [3/3] 用 foo2zjs 产出参考流 ref-hp1020.zjs ...
pushd "%FOO%"
foo2zjs.exe -r600x600 -g1020x660 -p1 -z1 < "%ART%\zjs-test.pbm" > "%ART%\ref-hp1020.zjs"
popd
echo 完成：%ART%\ref-hp1020.zjs
exit /b 0

:fail
echo 编译失败
exit /b 1
