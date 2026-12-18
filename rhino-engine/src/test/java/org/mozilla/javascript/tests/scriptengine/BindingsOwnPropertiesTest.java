package org.mozilla.javascript.tests.scriptengine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.script.Compilable;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mozilla.javascript.engine.RhinoScriptEngine;
import org.mozilla.javascript.engine.RhinoScriptEngineFactory;

/**
 * The bindings of the engine scope are the own properties of the global object, so the operations
 * that list own keys or read property descriptors have to agree with them (issue #2694).
 */
public class BindingsOwnPropertiesTest {

    private static ScriptEngineManager manager;
    private ScriptEngine engine;

    @BeforeAll
    public static void initManager() {
        manager = new ScriptEngineManager();
        manager.registerEngineName("rhino", new RhinoScriptEngineFactory());
    }

    private interface Check {
        void run() throws ScriptException;
    }

    /** Runs the check with a new engine in compiled mode, then with one in interpreted mode. */
    private void inBothModes(Check check) throws ScriptException {
        for (boolean interpreted : new boolean[] {false, true}) {
            engine = manager.getEngineByName("rhino");
            if (interpreted) {
                engine.put(RhinoScriptEngine.INTERPRETED_MODE, true);
            }
            check.run();
        }
    }

    /** Evaluates the expression and returns it as JSON, leaving out the engine's own keys. */
    private Object json(String expr) throws ScriptException {
        return engine.eval(
                "JSON.stringify("
                        + expr
                        + ", (k, v) => k === '"
                        + RhinoScriptEngine.INTERPRETED_MODE
                        + "' ? undefined : v)");
    }

    /**
     * The own keys of this, sorted, without the key the test may use to pick the interpreted mode.
     */
    private Object ownKeys(String function) throws ScriptException {
        return json(
                function
                        + "(this).filter(k => k !== '"
                        + RhinoScriptEngine.INTERPRETED_MODE
                        + "').sort()");
    }

    @Test
    public void putBindingIsListedByAllKeyOperations() throws ScriptException {
        inBothModes(
                () -> {
                    engine.put("foo", 1);
                    assertEquals("[\"foo\"]", ownKeys("Object.keys"));
                    assertEquals("[\"foo\"]", ownKeys("Object.getOwnPropertyNames"));
                    assertEquals("[\"foo\"]", ownKeys("Reflect.ownKeys"));
                    assertEquals("true", json("Object.hasOwn(this, 'foo')"));
                    assertEquals("{\"foo\":1}", json("Object.assign({}, this)"));
                    assertEquals("{\"foo\":1}", json("({...this})"));
                });
    }

    @Test
    public void putBindingHasDataDescriptor() throws ScriptException {
        inBothModes(
                () -> {
                    engine.put("foo", 1);
                    assertEquals(
                            "{\"value\":1,\"writable\":true,\"enumerable\":true,\"configurable\":true}",
                            json("Object.getOwnPropertyDescriptor(this, 'foo')"));
                    assertEquals(
                            "{\"value\":1,\"writable\":true,\"enumerable\":true,\"configurable\":true}",
                            json("Object.getOwnPropertyDescriptors(this).foo"));
                    assertEquals("true", json("this.propertyIsEnumerable('foo')"));
                    assertEquals(
                            "false",
                            json("Object.getOwnPropertyDescriptor(this, 'nope') !== undefined"));
                });
    }

    @Test
    public void varDescriptorReportsAssignedValue() throws ScriptException {
        inBothModes(
                () -> {
                    String read =
                            "this.bar + ' / ' + "
                                    + "(Object.getOwnPropertyDescriptor(this, 'bar') || {value: 'missing'}).value";
                    assertEquals("3 / 3", engine.eval("var bar = 3; " + read));
                    assertEquals("3 / 3", engine.eval(read));
                    assertEquals("4 / 4", engine.eval("bar = 4; " + read));
                    assertEquals(4, ((Number) engine.get("bar")).intValue());
                });
    }

    @Test
    public void varAndFunctionAreOwnKeys() throws ScriptException {
        inBothModes(
                () -> {
                    engine.eval("var bar = 3; function baz() {}");
                    assertEquals("[\"bar\",\"baz\"]", ownKeys("Object.getOwnPropertyNames"));
                    assertEquals(
                            "[\"bar\",\"baz\"]",
                            ownKeys("((o) => Object.keys(Object.assign({}, o)))"));
                    assertTrue(engine.getBindings(ScriptContext.ENGINE_SCOPE).containsKey("baz"));
                });
    }

    @Test
    public void bindingsChangedFromJavaAreSeen() throws ScriptException {
        inBothModes(
                () -> {
                    engine.put("foo", 1);
                    engine.eval("var bar = 2");
                    engine.getBindings(ScriptContext.ENGINE_SCOPE).remove("foo");
                    engine.put("bar", 5);
                    assertEquals("[\"bar\"]", ownKeys("Reflect.ownKeys"));
                    assertEquals("5", json("Object.getOwnPropertyDescriptor(this, 'bar').value"));
                    assertEquals(
                            "false",
                            json("Object.getOwnPropertyDescriptor(this, 'foo') !== undefined"));
                });
    }

    @Test
    public void deletedBindingIsGone() throws ScriptException {
        inBothModes(
                () -> {
                    engine.put("foo", 1);
                    engine.eval("delete this.foo");
                    assertFalse(engine.getBindings(ScriptContext.ENGINE_SCOPE).containsKey("foo"));
                    assertEquals("[]", ownKeys("Reflect.ownKeys"));
                });
    }

    @Test
    public void symbolKeysStillWork() throws ScriptException {
        inBothModes(
                () -> {
                    engine.put("foo", 1);
                    assertEquals(
                            "[\"foo\",\"Symbol(s)\"]",
                            engine.eval(
                                    "var s = Symbol('s'); this[s] = 2;"
                                            + " JSON.stringify(Reflect.ownKeys(this)"
                                            + ".filter(k => k !== 's' && k !== '"
                                            + RhinoScriptEngine.INTERPRETED_MODE
                                            + "').map(String))"));
                    assertEquals("2", json("Object.getOwnPropertyDescriptor(this, s).value"));
                });
    }

    @Test
    public void compiledScriptSeesBindings() throws ScriptException {
        inBothModes(
                () -> {
                    engine.put("foo", 1);
                    Object result =
                            ((Compilable) engine)
                                    .compile(
                                            "var bar = 3; JSON.stringify([Object.getOwnPropertyNames(this)"
                                                    + ".filter(k => k !== '"
                                                    + RhinoScriptEngine.INTERPRETED_MODE
                                                    + "').sort(),"
                                                    + " Object.getOwnPropertyDescriptor(this, 'bar').value])")
                                    .eval();
                    assertEquals("[[\"bar\",\"foo\"],3]", result);
                });
    }
}
