package id.lizaa.musemanager;

/** Penjaga input untuk WebView. Jangan hilangkan fokus editor saat mengubah mode. */
public final class KeyboardGuard {
    private KeyboardGuard() {}

    private static final String EDITABLE =
            "textarea,input:not([type]),input[type=text],input[type=search],input[type=email],"
            + "input[type=url],input[type=tel],input[type=number],input[type=password],"
            + "[contenteditable]:not([contenteditable=false]),[role=textbox],[role=searchbox]";

    static boolean current(int ticket, int latest, int page, int openPage, boolean locked) {
        return ticket == latest && page == openPage && !locked;
    }

    /** Simpan inputmode asli hanya selama kolom aktif dikunci. Tidak ada blur atau timer. */
    static String guardJs(boolean locked) {
        return "(function(){"
                + "if(!window.__mmTyping){"
                + "const selector='" + EDITABLE + "';let held=null,old=null;"
                + "const k={locked:false,last:null};"
                + "function release(){if(!held)return;"
                + "if(held.getAttribute('inputmode')==='none'){"
                + "if(old===null)held.removeAttribute('inputmode');else held.setAttribute('inputmode',old);}"
                + "held=null;old=null;}"
                + "function update(){const el=document.activeElement;"
                + "if(held&&(!k.locked||held!==el))release();"
                + "if(!el||!el.matches(selector))return;k.last=el;"
                + "if(k.locked&&!held){held=el;old=el.getAttribute('inputmode');"
                + "el.setAttribute('inputmode','none');}}"
                + "document.addEventListener('focusin',update,true);"
                + "document.addEventListener('focusout',release,true);"
                + "k.update=update;k.selector=selector;window.__mmTyping=k;}"
                + "window.__mmTyping.locked=" + locked + ";window.__mmTyping.update();})()";
    }

    static String forceFocusJs() {
        return "(function(){const k=window.__mmTyping;if(!k||k.locked)return 'none';"
                + "function allowed(e){return e&&e.isConnected&&!e.disabled&&!e.readOnly"
                + "&&e.matches(k.selector)&&e.getClientRects().length>0"
                + "&&getComputedStyle(e).visibility==='visible';}"
                + "const el=allowed(k.last)?k.last:Array.from(document.querySelectorAll(k.selector)).find(allowed);"
                + "if(!el)return 'none';if(document.activeElement!==el)el.focus();"
                + "return document.activeElement===el?'ok':'none';})()";
    }
}
