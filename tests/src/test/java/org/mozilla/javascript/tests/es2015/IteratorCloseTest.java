/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.javascript.tests.es2015;

import org.junit.jupiter.api.Test;
import org.mozilla.javascript.testutils.Utils;

/**
 * Built-ins that consume an iterator must call its "return" method only when they stop early, and
 * look it up only at that point. See issue #2627.
 */
public class IteratorCloseTest {

    private static final String SOURCE =
            Utils.lines(
                    "var log = [];",
                    "function source(values, options) {",
                    "  options = options || {};",
                    "  var index = 0;",
                    "  var iterator = {",
                    "    next: function () {",
                    "      log.push('next');",
                    "      if (options.nextThrows) throw new Error('next failed');",
                    "      return index < values.length",
                    "          ? { value: values[index++], done: false }",
                    "          : { value: undefined, done: true };",
                    "    }",
                    "  };",
                    "  if ('returnMethod' in options) {",
                    "    iterator['return'] = options.returnMethod;",
                    "  } else {",
                    "    Object.defineProperty(iterator, 'return', {",
                    "      get: function () {",
                    "        log.push('get return');",
                    "        return function () { log.push('return'); return {}; };",
                    "      }",
                    "    });",
                    "  }",
                    "  var iterable = {};",
                    "  iterable[Symbol.iterator] = function () { return iterator; };",
                    "  return iterable;",
                    "}",
                    "function run(fn) {",
                    "  log = [];",
                    "  var result;",
                    "  try {",
                    "    result = JSON.stringify(fn());",
                    "  } catch (e) {",
                    "    result = e.name + ': ' + e.message;",
                    "  }",
                    "  return result + ' | ' + log.join(', ');",
                    "}");

    private static void check(String expected, String body) {
        Utils.assertWithAllModes_ES6(expected, SOURCE + "run(function () { " + body + " });");
    }

    @Test
    public void arrayFromExhaustedDoesNotClose() {
        check("[1,2] | next, next, next", "return Array.from(source([1, 2]));");
    }

    @Test
    public void arrayFromNextThrowsDoesNotClose() {
        check("Error: next failed | next", "return Array.from(source([1], { nextThrows: true }));");
    }

    @Test
    public void arrayFromMapFunctionThrowsCloses() {
        check(
                "Error: map failed | next, get return, return",
                "return Array.from(source([1, 2]), function () { throw new Error('map failed'); });");
    }

    @Test
    public void arrayFromReturnNotCallableIsIgnoredWhenNotClosing() {
        check(
                "[1,2] | next, next, next",
                "return Array.from(source([1, 2], { returnMethod: 1 }));");
    }

    @Test
    public void arrayFromReturnThrowingAfterDoneIsNotCalled() {
        check(
                "[1] | next, next",
                "return Array.from(source([1], { returnMethod: function () {"
                        + " log.push('return'); throw new Error('closed'); } }));");
    }

    @Test
    public void errorFromReturnDoesNotReplaceOriginal() {
        check(
                "Error: map failed | next, return",
                "return Array.from(source([1], { returnMethod: function () {"
                        + " log.push('return'); throw new RangeError('closed'); } }),"
                        + " function () { throw new Error('map failed'); });");
    }

    @Test
    public void setNextThrowsDoesNotClose() {
        check(
                "Error: next failed | next",
                "return [...new Set(source([], { nextThrows: true }))];");
    }

    @Test
    public void mapExhaustedDoesNotClose() {
        check("[[1,2]] | next, next", "return [...new Map(source([[1, 2]]))];");
    }

    @Test
    public void mapBadEntryCloses() {
        check(
                "TypeError: Expected argument of type object, but instead had type number"
                        + " | next, get return, return",
                "return new Map(source([1]));");
    }

    @Test
    public void weakSetExhaustedDoesNotClose() {
        check("true | next, next", "var o = {}; return new WeakSet(source([o])).has(o);");
    }

    @Test
    public void spreadExhaustedDoesNotClose() {
        check("[1,2] | next, next, next", "return [...source([1, 2])];");
    }

    @Test
    public void objectFromEntriesExhaustedDoesNotClose() {
        check("{\"a\":1} | next, next", "return Object.fromEntries(source([['a', 1]]));");
    }

    @Test
    public void typedArrayFromExhaustedDoesNotClose() {
        check("[1,2] | next, next, next", "return Array.from(Int8Array.from(source([1, 2])));");
    }

    @Test
    public void groupByExhaustedDoesNotClose() {
        check(
                "{\"x\":[1]} | next, next",
                "return Object.groupBy(source([1]), function () { return 'x'; });");
    }

    private static final String SET_LIKE =
            Utils.lines(
                    "function setLike(returnMethod) {",
                    "  return {",
                    "    size: 2,",
                    "    has: function () { return true; },",
                    "    keys: function () {",
                    "      var it = {",
                    "        next: function () { log.push('next'); return { value: 9, done: false }; },",
                    "        'return': returnMethod",
                    "      };",
                    "      it[Symbol.iterator] = function () { return this; };",
                    "      return it;",
                    "    }",
                    "  };",
                    "}");

    @Test
    public void setMethodStoppingEarlyCloses() {
        Utils.assertWithAllModes_ES6(
                "false | next, return",
                SOURCE
                        + SET_LIKE
                        + "run(function () { return new Set([1]).isSupersetOf(setLike("
                        + "function () { log.push('return'); return {}; })); });");
    }

    @Test
    public void setMethodReturnResultMustBeObject() {
        Utils.assertWithAllModes_ES6(
                "TypeError: Expected argument of type object, but instead had type number"
                        + " | next, return",
                SOURCE
                        + SET_LIKE
                        + "run(function () { return new Set([1]).isSupersetOf(setLike("
                        + "function () { log.push('return'); return 1; })); });");
    }

    private static final String PROMISE_SUBCLASS =
            Utils.lines(
                    "var reason;",
                    "function P(executor) {",
                    "  executor(function () {}, function (e) { reason = e; });",
                    "}",
                    "P.resolve = function () { throw new Error('resolve failed'); };");

    private static void checkPromise(String combinator) {
        Utils.assertWithAllModes_ES6(
                combinator + ": Error: resolve failed | next, return",
                SOURCE
                        + PROMISE_SUBCLASS
                        + "log = [];"
                        + "Promise."
                        + combinator
                        + ".call(P, source([1], { returnMethod: function () {"
                        + " log.push('return'); throw new RangeError('closed'); } }));"
                        + "'"
                        + combinator
                        + ": ' + reason.name + ': ' + reason.message + ' | ' + log.join(', ');");
    }

    @Test
    public void promiseAllErrorFromReturnDoesNotReplaceOriginal() {
        checkPromise("all");
    }

    @Test
    public void promiseAllSettledErrorFromReturnDoesNotReplaceOriginal() {
        checkPromise("allSettled");
    }

    @Test
    public void promiseAnyErrorFromReturnDoesNotReplaceOriginal() {
        checkPromise("any");
    }

    @Test
    public void promiseRaceErrorFromReturnDoesNotReplaceOriginal() {
        checkPromise("race");
    }

    @Test
    public void promiseAllReturnNotCallableIsIgnoredWhenNotClosing() {
        Utils.assertWithAllModes_ES6(
                "undefined | next, next",
                SOURCE
                        + "var reason;"
                        + "function P(executor) {"
                        + "  executor(function () {}, function (e) { reason = e; });"
                        + "}"
                        + "P.resolve = function () { return { then: function () {} }; };"
                        + "log = [];"
                        + "Promise.all.call(P, source([1], { returnMethod: 1 }));"
                        + "reason + ' | ' + log.join(', ');");
    }
}
