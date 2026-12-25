// Preserve all existing combinations. ALT + MPI opens the companion panel.
document.addEventListener('DOMContentLoaded', () => {
  let armed = 0;
  const alt = document.getElementById('btn-alt');
  const mpi = document.getElementById('btn-mpi');
  alt?.addEventListener('click', () => { armed = Date.now() + 3000; }, true);
  mpi?.addEventListener('click', event => {
    if (Date.now() > armed) return;
    armed = 0;
    event.preventDefault(); event.stopImmediatePropagation();
    const dialog = document.createElement('dialog');
    dialog.style.cssText = 'width:92vw;height:88vh;padding:0;background:#07110d;border:1px solid #ffe228';
    const close = document.createElement('button'); close.textContent = 'Volver a Voicebox';
    close.style.cssText = 'padding:14px 22px;font:bold 22px Arial,sans-serif;background:#ffe228;color:#111;border:0;cursor:pointer';
    close.onclick = () => { dialog.close(); dialog.remove(); };
    const frame = document.createElement('iframe'); frame.src = '/integraciones';
    // For reading on the car's screen: only here, inside the voicebox, every page the frame loads (same origin:
    // /integraciones, /guardian/) is shown 1.5 times bigger; Guardian opened on its own is unchanged.
    frame.addEventListener('load', () => {
      try {
        const doc = frame.contentDocument;
        if (doc && !doc.getElementById('prex-zoom')) {
          const style = doc.createElement('style'); style.id = 'prex-zoom'; style.textContent = 'html { zoom: 1.5; }';
          (doc.head || doc.documentElement).appendChild(style);
        }
      } catch (e) { /* another origin: leave it as it is */ }
    });
    frame.title = 'Guardian y Atlas'; frame.style.cssText = 'width:100%;height:90%;border:0';
    dialog.append(close, frame); document.body.append(dialog); dialog.showModal();
    dialog.addEventListener('close', () => dialog.remove());
  }, true);
});
