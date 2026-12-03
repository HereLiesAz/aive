package com.hereliesaz.geministrator.providers.llm

import kotlinx.serialization.json.JsonPrimitive

/**
 * The page scripts every browser view shares for a signed-in chat page: fill the question box and press send, the way a person does. They read
 * the page's own controls (a text area or an editable element; a button labelled Send) and are NOT verified against the live pages (no account
 * here). Each returns a word the caller checks, so a page that does not match says so instead of silently doing nothing.
 */
object ChatPageScripts {
    /** The script that types [question] into the question box: `typed`, or `` when there is no box. The question is carried as a JSON literal. */
    fun typeQuestion(question: String): String = TYPE_QUESTION.replace("__QUESTION__", JsonPrimitive(question).toString())

    /** Sends what was typed: the send button if there is an enabled one, else Enter in the box. `sent`, or `` when there is no box. */
    const val SEND_QUESTION: String = """(function(){
        var all = document.querySelectorAll('button, [role=button]');
        for (var i = 0; i < all.length; i++) {
          var label = (all[i].getAttribute('aria-label') || '').trim();
          if (/^(send|submit|search|ask)/i.test(label) && !all[i].disabled) { all[i].click(); return 'sent'; }
        }
        var box = document.querySelector('textarea, [role=textbox], [contenteditable=true]');
        if (!box) return '';
        ['keydown', 'keypress', 'keyup'].forEach(function(type){
          box.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
        });
        return 'sent';
    })()"""

    private const val TYPE_QUESTION: String = """(function(){
        var box = document.querySelector('#prompt-textarea, rich-textarea .ql-editor, textarea, [role=textbox], [contenteditable=true]');
        if (!box) return '';
        box.focus();
        var text = __QUESTION__;
        if (box.tagName === 'TEXTAREA' || box.tagName === 'INPUT') {
          var setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(box), 'value').set;
          setter.call(box, text);
          box.dispatchEvent(new Event('input', { bubbles: true }));
        } else {
          document.execCommand('selectAll', false, null);
          document.execCommand('insertText', false, text);
        }
        return 'typed';
    })()"""
}
