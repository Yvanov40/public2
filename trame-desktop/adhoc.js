// Mac : signature « ad hoc » (sans compte développeur Apple), indispensable pour que l'appli démarre sur les Mac Apple
const { execSync } = require('child_process');
exports.default = async ctx => {
  if (ctx.electronPlatformName !== 'darwin') return;
  const app = `${ctx.appOutDir}/${ctx.packager.appInfo.productFilename}.app`;
  execSync(`codesign --force --deep --sign - "${app}"`, { stdio: 'inherit' });
};
