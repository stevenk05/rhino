/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.javascript;

import java.io.Closeable;
import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * This is a class that makes it easier to iterate over "iterator-like" objects as defined in the
 * ECMAScript spec. The caller is responsible for retrieving an object that implements the
 * "iterator" pattern. This class will follow that pattern and throw appropriate JavaScript
 * exceptions.
 *
 * <p>The pattern that the target class should follow is: * It must have a function property called
 * "next" * The function must return an object with a boolean value called "done". * If "done" is
 * true, then the returned object should also contain a "value" property. * If it has a function
 * property called "return" then it will be called when the caller stops iterating early.
 */
public class IteratorLikeIterable implements Iterable<Object>, Closeable {
    private final Context cx;
    private final VarScope scope;
    private final Callable next;
    private final Scriptable iterator;
    private boolean done;
    private boolean closed;

    public IteratorLikeIterable(Context cx, VarScope scope, Object target) {
        this.cx = cx;
        this.scope = scope;
        // This will throw if "next" is not a function or undefined
        var nextCall = ScriptRuntime.getPropAndThis(target, ES6Iterator.NEXT_METHOD, cx, scope);
        next = nextCall.getCallable();
        iterator = nextCall.getThis();
    }

    /**
     * Calls "return" if the caller stopped before the iterator reported "done" and no call to
     * "next" threw. Use try-with-resources so that an error from "return" does not replace the
     * exception that stopped the iteration.
     */
    @Override
    public void close() {
        if (closed || done) {
            return;
        }
        closed = true;
        Object retObj =
                ScriptRuntime.getObjectPropNoWarn(iterator, ES6Iterator.RETURN_PROPERTY, cx, scope);
        // We only care about "return" if it is not null or undefined
        if ((retObj == null) || Undefined.isUndefined(retObj)) {
            return;
        }
        if (!(retObj instanceof Callable)) {
            throw ScriptRuntime.notFunctionError(iterator, retObj, ES6Iterator.RETURN_PROPERTY);
        }
        Object result = ((Callable) retObj).call(cx, scope, iterator, ScriptRuntime.emptyArgs);
        if (!ScriptRuntime.isObject(result)) {
            throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeof(result));
        }
    }

    @Override
    public Itr iterator() {
        return new Itr();
    }

    public final class Itr implements Iterator<Object> {
        private Object nextVal;

        @Override
        public boolean hasNext() {
            if (done) {
                return false;
            }
            boolean ok = false;
            try {
                Object val = next.call(cx, scope, iterator, ScriptRuntime.emptyArgs);
                // This will throw if "val" is not an object.
                // "getObjectPropNoWarn" won't, so do this as follows.
                Object doneval =
                        ScriptableObject.getProperty(
                                ScriptableObject.ensureScriptable(val), ES6Iterator.DONE_PROPERTY);
                if (doneval == Scriptable.NOT_FOUND) {
                    doneval = Undefined.instance;
                }
                // It's OK if done is undefined.
                if (ScriptRuntime.toBoolean(doneval)) {
                    done = true;
                    return false;
                }
                nextVal =
                        ScriptRuntime.getObjectPropNoWarn(
                                val, ES6Iterator.VALUE_PROPERTY, cx, scope);
                ok = true;
                return true;
            } finally {
                if (!ok) {
                    // An iterator whose "next" threw must not be closed
                    done = true;
                }
            }
        }

        @Override
        public Object next() {
            if (done) {
                throw new NoSuchElementException();
            }
            return nextVal;
        }

        /** Find out if "hasNext" returned done without invoking the function again. */
        public boolean isDone() {
            return done;
        }

        /** Manually set "done." Used for exception handling in promises. */
        public void setDone(boolean done) {
            IteratorLikeIterable.this.done = done;
        }
    }
}
