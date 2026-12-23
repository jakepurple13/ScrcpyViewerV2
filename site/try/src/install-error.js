/** Why `pm install` failed, from what it printed; null when it worked. */
export function installError(output) {
  if (/^Success/m.test(output)) return null;
  const reason = /Failure \[(.*)\]/s.exec(output)?.[1];
  if (reason) return reason;
  if (/Failed to parse/.test(output)) return "This file is damaged or isn't an Android app.";
  const line = output.split('\n').map(l => l.trim()).find(l => l && !l.startsWith('Exception occurred'));
  return line?.replace(/^(?:[a-z]\w*\.)+\w+: /, '') || "The phone didn't say why.";
}
