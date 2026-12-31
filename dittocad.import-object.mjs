
import * as Li9za2lrby5tanM from './skiko.mjs';
import * as QGpzLWpvZGEvY29yZQ from '@js-joda/core';
import * as d2FzbTpqcy1zdHJpbmc from './dittocad.js-builtins.mjs';

const wasmJsTag = WebAssembly.JSTag;
const wasmTag = wasmJsTag ?? new WebAssembly.Tag({ parameters: ['externref'] });

// Placed here to give access to it from externals (js_code)
let wasmExports;

if (typeof process !== 'undefined' && process.release.name === 'node') {
    function doNotUseRequire() {
        throw new Error("Do not use top-level require. Prefer to use JS import or define your own require instead. Read more: https://kotl.in/r9txlt")
    }

    var require = new Proxy((function() {}), {
        apply(target, thisArg, argumentsList) {
            if (globalThis.require != null) {
                return globalThis.require.apply(thisArg, argumentsList);
            } else {
                doNotUseRequire();
            }
        },
        get(target, prop, receiver) {
            if (globalThis.require != null) {
                return Reflect.get(globalThis.require, prop);
            } else {
                doNotUseRequire();
            }
        },
    });
}

export function setWasmExports(exports) {
    wasmExports = exports;
}

const _ref_Li9za2lrby5tanM_ = Li9za2lrby5tanM;
const _ref_Li9za2lrby5tanM_c2tpa29BcGk = Li9za2lrby5tanM.skikoApi;
const _ref_QGpzLWpvZGEvY29yZQ_ = QGpzLWpvZGEvY29yZQ;

const cachedJsObjects = new WeakMap();
function getCachedJsObject(ref, ifNotCached) {
    if (typeof ref !== 'object' && typeof ref !== 'function') return ifNotCached;
    const cached = cachedJsObjects.get(ref);
    if (cached !== void 0) return cached;
    cachedJsObjects.set(ref, ifNotCached);
    return ifNotCached;
}

const js_code = {
    'kotlin.createJsError' : (message, cause) => new Error(message, { cause }),
    'kotlin.wasm.internal.jsThrow' : wasmTag === wasmJsTag ? (e) => { throw e; } : () => {},
    'kotlin.wasm.internal.getJsEmptyString' : () => '',
    'kotlin.wasm.internal.externrefToDouble' : (ref) => Number(ref),
    'kotlin.wasm.internal.externrefToInt' : (ref) => Number(ref),
    'kotlin.wasm.internal.intToExternref' : (x) => x,
    'kotlin.wasm.internal.doubleToExternref' : (x) => x,
    'kotlin.wasm.internal.externrefToBoolean' : (ref) => Boolean(ref),
    'kotlin.wasm.internal.getJsTrue' : () => true,
    'kotlin.wasm.internal.getJsFalse' : () => false,
    'kotlin.wasm.internal.externrefToString' : (ref) => String(ref),
    'kotlin.wasm.internal.externrefEquals' : (lhs, rhs) => lhs === rhs,
    'kotlin.wasm.internal.externrefHashCode' : 
    (() => {
    const dataView = new DataView(new ArrayBuffer(8));
    function numberHashCode(obj) {
        if ((obj | 0) === obj) {
            return obj | 0;
        } else {
            dataView.setFloat64(0, obj, true);
            return (dataView.getInt32(0, true) * 31 | 0) + dataView.getInt32(4, true) | 0;
        }
    }

    const hashCodes = new WeakMap();
    function getObjectHashCode(obj) {
        const res = hashCodes.get(obj);
        if (res === undefined) {
            const POW_2_32 = 4294967296;
            const hash = (Math.random() * POW_2_32) | 0;
            hashCodes.set(obj, hash);
            return hash;
        }
        return res;
    }

    function getStringHashCode(str) {
        var hash = 0;
        for (var i = 0; i < str.length; i++) {
            var code  = str.charCodeAt(i);
            hash  = (hash * 31 + code) | 0;
        }
        return hash;
    }

    return (obj) => {
        if (obj == null) {
            return 0;
        }
        switch (typeof obj) {
            case "object":
            case "function":
                return getObjectHashCode(obj);
            case "number":
                return numberHashCode(obj);
            case "boolean":
                return obj ? 1231 : 1237;
            default:
                return getStringHashCode(String(obj)); 
        }
    }
    })(),
    'kotlin.wasm.internal.isNullish' : (ref) => ref == null,
    'kotlin.wasm.internal.kotlinUIntToJsNumberUnsafe' : (x) => x >>> 0,
    'kotlin.wasm.internal.kotlinULongToJsBigIntUnsafe' : (x) => x & 0xFFFFFFFFFFFFFFFFn,
    'kotlin.wasm.internal.newJsArray' : () => [],
    'kotlin.wasm.internal.jsArrayPush' : (array, element) => { array.push(element); },
    'kotlin.wasm.internal.getCachedJsObject_$external_fun' : (p0, p1) => getCachedJsObject(p0, p1),
    'kotlin.wasm.internal.utoa32_$external_fun' : (p0) => String(p0),
    'kotlin.wasm.internal.utoa64_$external_fun' : (p0) => String(p0),
    'kotlin.wasm.internal.itoa32_$external_fun' : (p0) => String(p0),
    'kotlin.wasm.internal.itoa64_$external_fun' : (p0) => String(p0),
    'kotlin.js.jsCatch' : (f) => { 
        let result = null;
        try { 
            f();
        } catch (e) {
           result = e;
        }
        return result;
         },
    'kotlin.js.__convertKotlinClosureToJsClosure_0' : (f, trampoline) => getCachedJsObject(f, () => trampoline(f, )),
    'kotlin.js.jsThrow' : (e) => { throw e; },
    'kotlin.io.printlnImpl' : (message) => console.log(message),
    'kotlin.js.jsArrayGet' : (array, index) => array[index],
    'kotlin.js.jsArraySet' : (array, index, value) => { array[index] = value },
    'kotlin.js.JsArray_$external_fun' : () => new Array(),
    'kotlin.js.length_$external_prop_getter' : (_this) => _this.length,
    'kotlin.js.stackPlaceHolder_js_code' : () => (''),
    'kotlin.js.message_$external_prop_getter' : (_this) => _this.message,
    'kotlin.js.name_$external_prop_setter' : (_this, v) => _this.name = v,
    'kotlin.js.stack_$external_prop_getter' : (_this) => _this.stack,
    'kotlin.js.kotlinException_$external_prop_getter' : (_this) => _this.kotlinException,
    'kotlin.js.kotlinException_$external_prop_setter' : (_this, v) => _this.kotlinException = v,
    'kotlin.js.JsError_$external_class_instanceof' : (x) => x instanceof Error,
    'kotlin.js.JsNumber_$external_class_instanceof' : (x) => typeof x === 'number',
    'kotlin.js.JsNumber_$external_class_get' : () => JsNumber,
    'kotlin.js.JsString_$external_class_instanceof' : (x) => typeof x === 'string',
    'kotlin.js.JsString_$external_class_get' : () => JsString,
    'kotlin.js.then_$external_fun' : (_this, p0) => _this.then(p0),
    'kotlin.js.__convertKotlinClosureToJsClosure_1' : (f, trampoline) => getCachedJsObject(f, (p0) => trampoline(f, p0)),
    'kotlin.js.then_$external_fun_1' : (_this, p0, p1) => _this.then(p0, p1),
    'kotlin.js.catch_$external_fun' : (_this, p0) => _this.catch(p0),
    'kotlin.js.Promise_$external_class_instanceof' : (x) => x instanceof Promise,
    'kotlin.js.Promise_$external_class_get' : () => Promise,
    'kotlin.random.initialSeed' : () => ((Math.random() * Math.pow(2, 32)) | 0),
    'kotlin.wasm.internal.getJsClassName' : (jsKlass) => jsKlass.name,
    'kotlin.wasm.internal.instanceOf' : (ref, jsKlass) => ref instanceof jsKlass,
    'kotlin.wasm.internal.getConstructor' : (obj) => obj.constructor,
    'kotlin.time.Date_$external_fun' : () => new Date(),
    'kotlin.time.getTime_$external_fun' : (_this, ) => _this.getTime(),
    'kotlin.time.tryGetPerformance' : () => typeof globalThis !== 'undefined' && typeof globalThis.performance !== 'undefined' ? globalThis.performance : null,
    'kotlin.time.getPerformanceNow' : (performance) => performance.now(),
    'kotlin.time.dateNow' : () => Date.now(),
    'kotlinx.coroutines.tryGetProcess' : () => (typeof(process) !== 'undefined' && typeof(process.nextTick) === 'function') ? process : null,
    'kotlinx.coroutines.tryGetWindow' : () => (typeof(window) !== 'undefined' && window != null && typeof(window.addEventListener) === 'function') ? window : null,
    'kotlinx.coroutines.nextTick_$external_fun' : (_this, p0) => _this.nextTick(p0),
    'kotlinx.coroutines.createScheduleMessagePoster' : (process) => () => Promise.resolve(0).then(process),
    'kotlinx.coroutines.__callJsClosure_(()->Unit)' : (f, ) => f(),
    'kotlinx.coroutines.createRescheduleMessagePoster' : (window) => () => window.postMessage('dispatchCoroutine', '*'),
    'kotlinx.coroutines.subscribeToWindowMessages' : (window, process) => {
        const handler = (event) => {
            if (event.source == window && event.data == 'dispatchCoroutine') {
                event.stopPropagation();
                process();
            }
        }
        window.addEventListener('message', handler, true);
    },
    'kotlinx.coroutines.setTimeout' : (window, handler, timeout) => window.setTimeout(handler, timeout),
    'kotlinx.coroutines.clearTimeout' : (handle) => { if (typeof clearTimeout !== 'undefined') clearTimeout(handle); },
    'kotlinx.coroutines.clearTimeout_$external_fun' : (_this, p0) => _this.clearTimeout(p0),
    'kotlinx.coroutines.setTimeout_$external_fun' : (p0, p1) => setTimeout(p0, p1),
    'kotlinx.coroutines.internal.throwAsyncJsError' : (message, className, stack) => { 
            var error = new Error();
            error.message = message;
            error.name = className;
            error.stack = stack;
            if (typeof globalThis.reportError === 'function') {
                // Up-to-date browsers and some non-browser JS runtimes (Deno, Bun)
                globalThis.reportError(error);
            } else {
                // Fallback for old browsers (pre-2022), Node.js
                setTimeout(function () { throw error }, 0);
            }
         },
    'org.khronos.webgl.getMethodImplForInt8Array' : (obj, index) => obj[index],
    'org.khronos.webgl.getMethodImplForUint8Array' : (obj, index) => obj[index],
    'org.khronos.webgl.setMethodImplForUint8Array' : (obj, index, value) => { obj[index] = value; },
    'org.khronos.webgl.getMethodImplForInt32Array' : (obj, index) => obj[index],
    'org.khronos.webgl.setMethodImplForInt32Array' : (obj, index, value) => { obj[index] = value; },
    'org.khronos.webgl.getMethodImplForFloat32Array' : (obj, index) => obj[index],
    'org.khronos.webgl.setMethodImplForFloat32Array' : (obj, index, value) => { obj[index] = value; },
    'org.khronos.webgl.getMethodImplForUint32Array' : (obj, index) => obj[index],
    'org.khronos.webgl.getMethodImplForUint8ClampedArray' : (obj, index) => obj[index],
    'org.khronos.webgl.setMethodImplForUint32Array' : (obj, index, value) => { obj[index] = value; },
    'org.khronos.webgl.Int8Array_$external_fun' : (p0, p1, p2, isDefault0, isDefault1) => new Int8Array(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.khronos.webgl.length_$external_prop_getter' : (_this) => _this.length,
    'org.khronos.webgl.ArrayBuffer_$external_fun' : (p0) => new ArrayBuffer(p0),
    'org.khronos.webgl.byteLength_$external_prop_getter' : (_this) => _this.byteLength,
    'org.khronos.webgl.getSupportedExtensions_$external_fun' : (_this, ) => _this.getSupportedExtensions(),
    'org.khronos.webgl.getExtension_$external_fun' : (_this, p0) => _this.getExtension(p0),
    'org.khronos.webgl.activeTexture_$external_fun' : (_this, p0) => _this.activeTexture(p0),
    'org.khronos.webgl.attachShader_$external_fun' : (_this, p0, p1) => _this.attachShader(p0, p1),
    'org.khronos.webgl.bindBuffer_$external_fun' : (_this, p0, p1) => _this.bindBuffer(p0, p1),
    'org.khronos.webgl.bindFramebuffer_$external_fun' : (_this, p0, p1) => _this.bindFramebuffer(p0, p1),
    'org.khronos.webgl.bindRenderbuffer_$external_fun' : (_this, p0, p1) => _this.bindRenderbuffer(p0, p1),
    'org.khronos.webgl.bindTexture_$external_fun' : (_this, p0, p1) => _this.bindTexture(p0, p1),
    'org.khronos.webgl.blendFunc_$external_fun' : (_this, p0, p1) => _this.blendFunc(p0, p1),
    'org.khronos.webgl.bufferData_$external_fun' : (_this, p0, p1, p2) => _this.bufferData(p0, p1, p2),
    'org.khronos.webgl.checkFramebufferStatus_$external_fun' : (_this, p0) => _this.checkFramebufferStatus(p0),
    'org.khronos.webgl.clear_$external_fun' : (_this, p0) => _this.clear(p0),
    'org.khronos.webgl.clearDepth_$external_fun' : (_this, p0) => _this.clearDepth(p0),
    'org.khronos.webgl.compileShader_$external_fun' : (_this, p0) => _this.compileShader(p0),
    'org.khronos.webgl.createBuffer_$external_fun' : (_this, ) => _this.createBuffer(),
    'org.khronos.webgl.createFramebuffer_$external_fun' : (_this, ) => _this.createFramebuffer(),
    'org.khronos.webgl.createProgram_$external_fun' : (_this, ) => _this.createProgram(),
    'org.khronos.webgl.createRenderbuffer_$external_fun' : (_this, ) => _this.createRenderbuffer(),
    'org.khronos.webgl.createShader_$external_fun' : (_this, p0) => _this.createShader(p0),
    'org.khronos.webgl.createTexture_$external_fun' : (_this, ) => _this.createTexture(),
    'org.khronos.webgl.cullFace_$external_fun' : (_this, p0) => _this.cullFace(p0),
    'org.khronos.webgl.deleteBuffer_$external_fun' : (_this, p0) => _this.deleteBuffer(p0),
    'org.khronos.webgl.deleteFramebuffer_$external_fun' : (_this, p0) => _this.deleteFramebuffer(p0),
    'org.khronos.webgl.deleteProgram_$external_fun' : (_this, p0) => _this.deleteProgram(p0),
    'org.khronos.webgl.deleteRenderbuffer_$external_fun' : (_this, p0) => _this.deleteRenderbuffer(p0),
    'org.khronos.webgl.deleteShader_$external_fun' : (_this, p0) => _this.deleteShader(p0),
    'org.khronos.webgl.deleteTexture_$external_fun' : (_this, p0) => _this.deleteTexture(p0),
    'org.khronos.webgl.depthFunc_$external_fun' : (_this, p0) => _this.depthFunc(p0),
    'org.khronos.webgl.depthMask_$external_fun' : (_this, p0) => _this.depthMask(p0),
    'org.khronos.webgl.disable_$external_fun' : (_this, p0) => _this.disable(p0),
    'org.khronos.webgl.drawElements_$external_fun' : (_this, p0, p1, p2, p3) => _this.drawElements(p0, p1, p2, p3),
    'org.khronos.webgl.enable_$external_fun' : (_this, p0) => _this.enable(p0),
    'org.khronos.webgl.enableVertexAttribArray_$external_fun' : (_this, p0) => _this.enableVertexAttribArray(p0),
    'org.khronos.webgl.finish_$external_fun' : (_this, ) => _this.finish(),
    'org.khronos.webgl.framebufferRenderbuffer_$external_fun' : (_this, p0, p1, p2, p3) => _this.framebufferRenderbuffer(p0, p1, p2, p3),
    'org.khronos.webgl.framebufferTexture2D_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.framebufferTexture2D(p0, p1, p2, p3, p4),
    'org.khronos.webgl.generateMipmap_$external_fun' : (_this, p0) => _this.generateMipmap(p0),
    'org.khronos.webgl.getParameter_$external_fun' : (_this, p0) => _this.getParameter(p0),
    'org.khronos.webgl.getProgramParameter_$external_fun' : (_this, p0, p1) => _this.getProgramParameter(p0, p1),
    'org.khronos.webgl.getProgramInfoLog_$external_fun' : (_this, p0) => _this.getProgramInfoLog(p0),
    'org.khronos.webgl.getShaderParameter_$external_fun' : (_this, p0, p1) => _this.getShaderParameter(p0, p1),
    'org.khronos.webgl.getShaderInfoLog_$external_fun' : (_this, p0) => _this.getShaderInfoLog(p0),
    'org.khronos.webgl.getUniformLocation_$external_fun' : (_this, p0, p1) => _this.getUniformLocation(p0, p1),
    'org.khronos.webgl.lineWidth_$external_fun' : (_this, p0) => _this.lineWidth(p0),
    'org.khronos.webgl.linkProgram_$external_fun' : (_this, p0) => _this.linkProgram(p0),
    'org.khronos.webgl.pixelStorei_$external_fun' : (_this, p0, p1) => _this.pixelStorei(p0, p1),
    'org.khronos.webgl.renderbufferStorage_$external_fun' : (_this, p0, p1, p2, p3) => _this.renderbufferStorage(p0, p1, p2, p3),
    'org.khronos.webgl.shaderSource_$external_fun' : (_this, p0, p1) => _this.shaderSource(p0, p1),
    'org.khronos.webgl.texImage2D_$external_fun' : (_this, p0, p1, p2, p3, p4, p5, p6, p7, p8) => _this.texImage2D(p0, p1, p2, p3, p4, p5, p6, p7, p8),
    'org.khronos.webgl.texImage2D_$external_fun_1' : (_this, p0, p1, p2, p3, p4, p5) => _this.texImage2D(p0, p1, p2, p3, p4, p5),
    'org.khronos.webgl.texParameteri_$external_fun' : (_this, p0, p1, p2) => _this.texParameteri(p0, p1, p2),
    'org.khronos.webgl.uniform1f_$external_fun' : (_this, p0, p1) => _this.uniform1f(p0, p1),
    'org.khronos.webgl.uniform1fv_$external_fun' : (_this, p0, p1) => _this.uniform1fv(p0, p1),
    'org.khronos.webgl.uniform1i_$external_fun' : (_this, p0, p1) => _this.uniform1i(p0, p1),
    'org.khronos.webgl.uniform1iv_$external_fun' : (_this, p0, p1) => _this.uniform1iv(p0, p1),
    'org.khronos.webgl.uniform2f_$external_fun' : (_this, p0, p1, p2) => _this.uniform2f(p0, p1, p2),
    'org.khronos.webgl.uniform2fv_$external_fun' : (_this, p0, p1) => _this.uniform2fv(p0, p1),
    'org.khronos.webgl.uniform2i_$external_fun' : (_this, p0, p1, p2) => _this.uniform2i(p0, p1, p2),
    'org.khronos.webgl.uniform2iv_$external_fun' : (_this, p0, p1) => _this.uniform2iv(p0, p1),
    'org.khronos.webgl.uniform3f_$external_fun' : (_this, p0, p1, p2, p3) => _this.uniform3f(p0, p1, p2, p3),
    'org.khronos.webgl.uniform3fv_$external_fun' : (_this, p0, p1) => _this.uniform3fv(p0, p1),
    'org.khronos.webgl.uniform3i_$external_fun' : (_this, p0, p1, p2, p3) => _this.uniform3i(p0, p1, p2, p3),
    'org.khronos.webgl.uniform3iv_$external_fun' : (_this, p0, p1) => _this.uniform3iv(p0, p1),
    'org.khronos.webgl.uniform4f_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.uniform4f(p0, p1, p2, p3, p4),
    'org.khronos.webgl.uniform4fv_$external_fun' : (_this, p0, p1) => _this.uniform4fv(p0, p1),
    'org.khronos.webgl.uniform4i_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.uniform4i(p0, p1, p2, p3, p4),
    'org.khronos.webgl.uniform4iv_$external_fun' : (_this, p0, p1) => _this.uniform4iv(p0, p1),
    'org.khronos.webgl.uniformMatrix2fv_$external_fun' : (_this, p0, p1, p2) => _this.uniformMatrix2fv(p0, p1, p2),
    'org.khronos.webgl.uniformMatrix3fv_$external_fun' : (_this, p0, p1, p2) => _this.uniformMatrix3fv(p0, p1, p2),
    'org.khronos.webgl.uniformMatrix4fv_$external_fun' : (_this, p0, p1, p2) => _this.uniformMatrix4fv(p0, p1, p2),
    'org.khronos.webgl.useProgram_$external_fun' : (_this, p0) => _this.useProgram(p0),
    'org.khronos.webgl.vertexAttribPointer_$external_fun' : (_this, p0, p1, p2, p3, p4, p5) => _this.vertexAttribPointer(p0, p1, p2, p3, p4, p5),
    'org.khronos.webgl.viewport_$external_fun' : (_this, p0, p1, p2, p3) => _this.viewport(p0, p1, p2, p3),
    'org.khronos.webgl.DEPTH_BUFFER_BIT_$external_prop_getter' : (_this) => _this.DEPTH_BUFFER_BIT,
    'org.khronos.webgl.COLOR_BUFFER_BIT_$external_prop_getter' : (_this) => _this.COLOR_BUFFER_BIT,
    'org.khronos.webgl.POINTS_$external_prop_getter' : (_this) => _this.POINTS,
    'org.khronos.webgl.LINES_$external_prop_getter' : (_this) => _this.LINES,
    'org.khronos.webgl.TRIANGLES_$external_prop_getter' : (_this) => _this.TRIANGLES,
    'org.khronos.webgl.TRIANGLE_STRIP_$external_prop_getter' : (_this) => _this.TRIANGLE_STRIP,
    'org.khronos.webgl.ONE_$external_prop_getter' : (_this) => _this.ONE,
    'org.khronos.webgl.SRC_ALPHA_$external_prop_getter' : (_this) => _this.SRC_ALPHA,
    'org.khronos.webgl.ONE_MINUS_SRC_ALPHA_$external_prop_getter' : (_this) => _this.ONE_MINUS_SRC_ALPHA,
    'org.khronos.webgl.ARRAY_BUFFER_$external_prop_getter' : (_this) => _this.ARRAY_BUFFER,
    'org.khronos.webgl.ELEMENT_ARRAY_BUFFER_$external_prop_getter' : (_this) => _this.ELEMENT_ARRAY_BUFFER,
    'org.khronos.webgl.STATIC_DRAW_$external_prop_getter' : (_this) => _this.STATIC_DRAW,
    'org.khronos.webgl.DYNAMIC_DRAW_$external_prop_getter' : (_this) => _this.DYNAMIC_DRAW,
    'org.khronos.webgl.FRONT_$external_prop_getter' : (_this) => _this.FRONT,
    'org.khronos.webgl.BACK_$external_prop_getter' : (_this) => _this.BACK,
    'org.khronos.webgl.CULL_FACE_$external_prop_getter' : (_this) => _this.CULL_FACE,
    'org.khronos.webgl.BLEND_$external_prop_getter' : (_this) => _this.BLEND,
    'org.khronos.webgl.DEPTH_TEST_$external_prop_getter' : (_this) => _this.DEPTH_TEST,
    'org.khronos.webgl.SCISSOR_TEST_$external_prop_getter' : (_this) => _this.SCISSOR_TEST,
    'org.khronos.webgl.SAMPLES_$external_prop_getter' : (_this) => _this.SAMPLES,
    'org.khronos.webgl.UNSIGNED_BYTE_$external_prop_getter' : (_this) => _this.UNSIGNED_BYTE,
    'org.khronos.webgl.INT_$external_prop_getter' : (_this) => _this.INT,
    'org.khronos.webgl.UNSIGNED_INT_$external_prop_getter' : (_this) => _this.UNSIGNED_INT,
    'org.khronos.webgl.FLOAT_$external_prop_getter' : (_this) => _this.FLOAT,
    'org.khronos.webgl.RGB_$external_prop_getter' : (_this) => _this.RGB,
    'org.khronos.webgl.RGBA_$external_prop_getter' : (_this) => _this.RGBA,
    'org.khronos.webgl.FRAGMENT_SHADER_$external_prop_getter' : (_this) => _this.FRAGMENT_SHADER,
    'org.khronos.webgl.VERTEX_SHADER_$external_prop_getter' : (_this) => _this.VERTEX_SHADER,
    'org.khronos.webgl.MAX_TEXTURE_IMAGE_UNITS_$external_prop_getter' : (_this) => _this.MAX_TEXTURE_IMAGE_UNITS,
    'org.khronos.webgl.LINK_STATUS_$external_prop_getter' : (_this) => _this.LINK_STATUS,
    'org.khronos.webgl.NEVER_$external_prop_getter' : (_this) => _this.NEVER,
    'org.khronos.webgl.LESS_$external_prop_getter' : (_this) => _this.LESS,
    'org.khronos.webgl.EQUAL_$external_prop_getter' : (_this) => _this.EQUAL,
    'org.khronos.webgl.LEQUAL_$external_prop_getter' : (_this) => _this.LEQUAL,
    'org.khronos.webgl.GREATER_$external_prop_getter' : (_this) => _this.GREATER,
    'org.khronos.webgl.NOTEQUAL_$external_prop_getter' : (_this) => _this.NOTEQUAL,
    'org.khronos.webgl.GEQUAL_$external_prop_getter' : (_this) => _this.GEQUAL,
    'org.khronos.webgl.ALWAYS_$external_prop_getter' : (_this) => _this.ALWAYS,
    'org.khronos.webgl.NEAREST_$external_prop_getter' : (_this) => _this.NEAREST,
    'org.khronos.webgl.LINEAR_$external_prop_getter' : (_this) => _this.LINEAR,
    'org.khronos.webgl.NEAREST_MIPMAP_NEAREST_$external_prop_getter' : (_this) => _this.NEAREST_MIPMAP_NEAREST,
    'org.khronos.webgl.LINEAR_MIPMAP_NEAREST_$external_prop_getter' : (_this) => _this.LINEAR_MIPMAP_NEAREST,
    'org.khronos.webgl.NEAREST_MIPMAP_LINEAR_$external_prop_getter' : (_this) => _this.NEAREST_MIPMAP_LINEAR,
    'org.khronos.webgl.LINEAR_MIPMAP_LINEAR_$external_prop_getter' : (_this) => _this.LINEAR_MIPMAP_LINEAR,
    'org.khronos.webgl.TEXTURE_MAG_FILTER_$external_prop_getter' : (_this) => _this.TEXTURE_MAG_FILTER,
    'org.khronos.webgl.TEXTURE_MIN_FILTER_$external_prop_getter' : (_this) => _this.TEXTURE_MIN_FILTER,
    'org.khronos.webgl.TEXTURE_WRAP_S_$external_prop_getter' : (_this) => _this.TEXTURE_WRAP_S,
    'org.khronos.webgl.TEXTURE_WRAP_T_$external_prop_getter' : (_this) => _this.TEXTURE_WRAP_T,
    'org.khronos.webgl.TEXTURE_2D_$external_prop_getter' : (_this) => _this.TEXTURE_2D,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_POSITIVE_X_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP_POSITIVE_X,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_NEGATIVE_X_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP_NEGATIVE_X,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_POSITIVE_Y_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP_POSITIVE_Y,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_NEGATIVE_Y_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP_NEGATIVE_Y,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_POSITIVE_Z_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP_POSITIVE_Z,
    'org.khronos.webgl.TEXTURE_CUBE_MAP_NEGATIVE_Z_$external_prop_getter' : (_this) => _this.TEXTURE_CUBE_MAP_NEGATIVE_Z,
    'org.khronos.webgl.TEXTURE0_$external_prop_getter' : (_this) => _this.TEXTURE0,
    'org.khronos.webgl.REPEAT_$external_prop_getter' : (_this) => _this.REPEAT,
    'org.khronos.webgl.CLAMP_TO_EDGE_$external_prop_getter' : (_this) => _this.CLAMP_TO_EDGE,
    'org.khronos.webgl.MIRRORED_REPEAT_$external_prop_getter' : (_this) => _this.MIRRORED_REPEAT,
    'org.khronos.webgl.COMPILE_STATUS_$external_prop_getter' : (_this) => _this.COMPILE_STATUS,
    'org.khronos.webgl.FRAMEBUFFER_$external_prop_getter' : (_this) => _this.FRAMEBUFFER,
    'org.khronos.webgl.RENDERBUFFER_$external_prop_getter' : (_this) => _this.RENDERBUFFER,
    'org.khronos.webgl.COLOR_ATTACHMENT0_$external_prop_getter' : (_this) => _this.COLOR_ATTACHMENT0,
    'org.khronos.webgl.DEPTH_ATTACHMENT_$external_prop_getter' : (_this) => _this.DEPTH_ATTACHMENT,
    'org.khronos.webgl.NONE_$external_prop_getter' : (_this) => _this.NONE,
    'org.khronos.webgl.FRAMEBUFFER_COMPLETE_$external_prop_getter' : (_this) => _this.FRAMEBUFFER_COMPLETE,
    'org.khronos.webgl.UNPACK_COLORSPACE_CONVERSION_WEBGL_$external_prop_getter' : (_this) => _this.UNPACK_COLORSPACE_CONVERSION_WEBGL,
    'org.khronos.webgl.Companion_$external_object_getInstance' : () => WebGLRenderingContext,
    'org.khronos.webgl.WebGLShader_$external_class_instanceof' : (x) => x instanceof WebGLShader,
    'org.khronos.webgl.WebGLShader_$external_class_get' : () => WebGLShader,
    'org.khronos.webgl.WebGLBuffer_$external_class_instanceof' : (x) => x instanceof WebGLBuffer,
    'org.khronos.webgl.WebGLBuffer_$external_class_get' : () => WebGLBuffer,
    'org.khronos.webgl.WebGLFramebuffer_$external_class_instanceof' : (x) => x instanceof WebGLFramebuffer,
    'org.khronos.webgl.WebGLFramebuffer_$external_class_get' : () => WebGLFramebuffer,
    'org.khronos.webgl.WebGLRenderbuffer_$external_class_instanceof' : (x) => x instanceof WebGLRenderbuffer,
    'org.khronos.webgl.WebGLRenderbuffer_$external_class_get' : () => WebGLRenderbuffer,
    'org.khronos.webgl.WebGLTexture_$external_class_instanceof' : (x) => x instanceof WebGLTexture,
    'org.khronos.webgl.WebGLTexture_$external_class_get' : () => WebGLTexture,
    'org.khronos.webgl.WebGLUniformLocation_$external_class_instanceof' : (x) => x instanceof WebGLUniformLocation,
    'org.khronos.webgl.WebGLUniformLocation_$external_class_get' : () => WebGLUniformLocation,
    'org.khronos.webgl.Float32Array_$external_fun' : (p0) => new Float32Array(p0),
    'org.khronos.webgl.Float32Array_$external_fun_1' : (p0, p1, p2, isDefault0, isDefault1) => new Float32Array(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.khronos.webgl.length_$external_prop_getter_1' : (_this) => _this.length,
    'org.khronos.webgl.set_$external_fun' : (_this, p0, p1, isDefault0) => _this.set(p0, isDefault0 ? undefined : p1, ),
    'org.khronos.webgl.Float32Array_$external_class_instanceof' : (x) => x instanceof Float32Array,
    'org.khronos.webgl.Float32Array_$external_class_get' : () => Float32Array,
    'org.khronos.webgl.Int32Array_$external_fun' : (p0) => new Int32Array(p0),
    'org.khronos.webgl.Int32Array_$external_fun_1' : (p0, p1, p2, isDefault0, isDefault1) => new Int32Array(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.khronos.webgl.set_$external_fun_1' : (_this, p0, p1, isDefault0) => _this.set(p0, isDefault0 ? undefined : p1, ),
    'org.khronos.webgl.Int32Array_$external_class_instanceof' : (x) => x instanceof Int32Array,
    'org.khronos.webgl.Int32Array_$external_class_get' : () => Int32Array,
    'org.khronos.webgl.Uint8Array_$external_fun' : (p0) => new Uint8Array(p0),
    'org.khronos.webgl.Uint8Array_$external_fun_1' : (p0, p1, p2, isDefault0, isDefault1) => new Uint8Array(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.khronos.webgl.length_$external_prop_getter_2' : (_this) => _this.length,
    'org.khronos.webgl.set_$external_fun_2' : (_this, p0, p1, isDefault0) => _this.set(p0, isDefault0 ? undefined : p1, ),
    'org.khronos.webgl.Uint8Array_$external_class_instanceof' : (x) => x instanceof Uint8Array,
    'org.khronos.webgl.Uint8Array_$external_class_get' : () => Uint8Array,
    'org.khronos.webgl.Uint16Array_$external_fun' : (p0, p1, p2, isDefault0, isDefault1) => new Uint16Array(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.khronos.webgl.set_$external_fun_3' : (_this, p0, p1, isDefault0) => _this.set(p0, isDefault0 ? undefined : p1, ),
    'org.khronos.webgl.Uint16Array_$external_class_instanceof' : (x) => x instanceof Uint16Array,
    'org.khronos.webgl.Uint16Array_$external_class_get' : () => Uint16Array,
    'org.khronos.webgl.DataView_$external_fun' : (p0, p1, p2, isDefault0, isDefault1) => new DataView(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.khronos.webgl.buffer_$external_prop_getter' : (_this) => _this.buffer,
    'org.khronos.webgl.getInt8_$external_fun' : (_this, p0) => _this.getInt8(p0),
    'org.khronos.webgl.getInt32_$external_fun' : (_this, p0, p1, isDefault0) => _this.getInt32(p0, isDefault0 ? undefined : p1, ),
    'org.khronos.webgl.getFloat32_$external_fun' : (_this, p0, p1, isDefault0) => _this.getFloat32(p0, isDefault0 ? undefined : p1, ),
    'org.khronos.webgl.setInt8_$external_fun' : (_this, p0, p1) => _this.setInt8(p0, p1),
    'org.khronos.webgl.setInt32_$external_fun' : (_this, p0, p1, p2, isDefault0) => _this.setInt32(p0, p1, isDefault0 ? undefined : p2, ),
    'org.khronos.webgl.setFloat32_$external_fun' : (_this, p0, p1, p2, isDefault0) => _this.setFloat32(p0, p1, isDefault0 ? undefined : p2, ),
    'org.khronos.webgl.DataView_$external_class_instanceof' : (x) => x instanceof DataView,
    'org.khronos.webgl.DataView_$external_class_get' : () => DataView,
    'org.khronos.webgl.Uint32Array_$external_fun' : (p0) => new Uint32Array(p0),
    'org.khronos.webgl.Uint32Array_$external_fun_1' : (p0, p1, p2, isDefault0, isDefault1) => new Uint32Array(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'org.w3c.dom.clipboard.clipboardData_$external_prop_getter' : (_this) => _this.clipboardData,
    'org.w3c.dom.clipboard.ClipboardEvent_$external_class_instanceof' : (x) => x instanceof ClipboardEvent,
    'org.w3c.dom.clipboard.writeText_$external_fun' : (_this, p0) => _this.writeText(p0),
    'org.w3c.dom.css.cssText_$external_prop_setter' : (_this, v) => _this.cssText = v,
    'org.w3c.dom.css.background_$external_prop_setter' : (_this, v) => _this.background = v,
    'org.w3c.dom.css.cursor_$external_prop_setter' : (_this, v) => _this.cursor = v,
    'org.w3c.dom.css.display_$external_prop_setter' : (_this, v) => _this.display = v,
    'org.w3c.dom.css.fontSize_$external_prop_getter' : (_this) => _this.fontSize,
    'org.w3c.dom.css.fontSize_$external_prop_setter' : (_this, v) => _this.fontSize = v,
    'org.w3c.dom.css.height_$external_prop_setter' : (_this, v) => _this.height = v,
    'org.w3c.dom.css.left_$external_prop_setter' : (_this, v) => _this.left = v,
    'org.w3c.dom.css.opacity_$external_prop_setter' : (_this, v) => _this.opacity = v,
    'org.w3c.dom.css.outline_$external_prop_setter' : (_this, v) => _this.outline = v,
    'org.w3c.dom.css.position_$external_prop_setter' : (_this, v) => _this.position = v,
    'org.w3c.dom.css.top_$external_prop_setter' : (_this, v) => _this.top = v,
    'org.w3c.dom.css.whiteSpace_$external_prop_setter' : (_this, v) => _this.whiteSpace = v,
    'org.w3c.dom.css.width_$external_prop_setter' : (_this, v) => _this.width = v,
    'org.w3c.dom.css.zIndex_$external_prop_setter' : (_this, v) => _this.zIndex = v,
    'org.w3c.dom.css.setProperty_$external_fun' : (_this, p0, p1, p2, isDefault0) => _this.setProperty(p0, p1, isDefault0 ? undefined : p2, ),
    'org.w3c.dom.css.style_$external_prop_getter' : (_this) => _this.style,
    'org.w3c.dom.events.key_$external_prop_getter' : (_this) => _this.key,
    'org.w3c.dom.events.code_$external_prop_getter' : (_this) => _this.code,
    'org.w3c.dom.events.ctrlKey_$external_prop_getter' : (_this) => _this.ctrlKey,
    'org.w3c.dom.events.shiftKey_$external_prop_getter' : (_this) => _this.shiftKey,
    'org.w3c.dom.events.altKey_$external_prop_getter' : (_this) => _this.altKey,
    'org.w3c.dom.events.metaKey_$external_prop_getter' : (_this) => _this.metaKey,
    'org.w3c.dom.events.repeat_$external_prop_getter' : (_this) => _this.repeat,
    'org.w3c.dom.events.isComposing_$external_prop_getter' : (_this) => _this.isComposing,
    'org.w3c.dom.events.keyCode_$external_prop_getter' : (_this) => _this.keyCode,
    'org.w3c.dom.events.KeyboardEvent_$external_class_instanceof' : (x) => x instanceof KeyboardEvent,
    'org.w3c.dom.events.KeyboardEvent_$external_class_get' : () => KeyboardEvent,
    'org.w3c.dom.events.type_$external_prop_getter' : (_this) => _this.type,
    'org.w3c.dom.events.target_$external_prop_getter' : (_this) => _this.target,
    'org.w3c.dom.events.cancelable_$external_prop_getter' : (_this) => _this.cancelable,
    'org.w3c.dom.events.timeStamp_$external_prop_getter' : (_this) => _this.timeStamp,
    'org.w3c.dom.events.stopPropagation_$external_fun' : (_this, ) => _this.stopPropagation(),
    'org.w3c.dom.events.stopImmediatePropagation_$external_fun' : (_this, ) => _this.stopImmediatePropagation(),
    'org.w3c.dom.events.preventDefault_$external_fun' : (_this, ) => _this.preventDefault(),
    'org.w3c.dom.events.Event_$external_class_instanceof' : (x) => x instanceof Event,
    'org.w3c.dom.events.Event_$external_class_get' : () => Event,
    'org.w3c.dom.events.deltaX_$external_prop_getter' : (_this) => _this.deltaX,
    'org.w3c.dom.events.deltaY_$external_prop_getter' : (_this) => _this.deltaY,
    'org.w3c.dom.events.deltaMode_$external_prop_getter' : (_this) => _this.deltaMode,
    'org.w3c.dom.events.DOM_DELTA_PIXEL_$external_prop_getter' : (_this) => _this.DOM_DELTA_PIXEL,
    'org.w3c.dom.events.DOM_DELTA_LINE_$external_prop_getter' : (_this) => _this.DOM_DELTA_LINE,
    'org.w3c.dom.events.DOM_DELTA_PAGE_$external_prop_getter' : (_this) => _this.DOM_DELTA_PAGE,
    'org.w3c.dom.events.Companion_$external_object_getInstance' : () => WheelEvent,
    'org.w3c.dom.events.WheelEvent_$external_class_instanceof' : (x) => x instanceof WheelEvent,
    'org.w3c.dom.events.WheelEvent_$external_class_get' : () => WheelEvent,
    'org.w3c.dom.events.addEventListener_$external_fun' : (_this, p0, p1, p2) => _this.addEventListener(p0, p1, p2),
    'org.w3c.dom.events.addEventListener_$external_fun_1' : (_this, p0, p1, p2) => _this.addEventListener(p0, p1, p2),
    'org.w3c.dom.events.addEventListener_$external_fun_2' : (_this, p0, p1) => _this.addEventListener(p0, p1),
    'org.w3c.dom.events.addEventListener_$external_fun_3' : (_this, p0, p1) => _this.addEventListener(p0, p1),
    'org.w3c.dom.events.removeEventListener_$external_fun' : (_this, p0, p1, p2) => _this.removeEventListener(p0, p1, p2),
    'org.w3c.dom.events.removeEventListener_$external_fun_1' : (_this, p0, p1) => _this.removeEventListener(p0, p1),
    'org.w3c.dom.events.removeEventListener_$external_fun_2' : (_this, p0, p1) => _this.removeEventListener(p0, p1),
    'org.w3c.dom.events.clientX_$external_prop_getter' : (_this) => _this.clientX,
    'org.w3c.dom.events.clientY_$external_prop_getter' : (_this) => _this.clientY,
    'org.w3c.dom.events.ctrlKey_$external_prop_getter_1' : (_this) => _this.ctrlKey,
    'org.w3c.dom.events.shiftKey_$external_prop_getter_1' : (_this) => _this.shiftKey,
    'org.w3c.dom.events.altKey_$external_prop_getter_1' : (_this) => _this.altKey,
    'org.w3c.dom.events.metaKey_$external_prop_getter_1' : (_this) => _this.metaKey,
    'org.w3c.dom.events.button_$external_prop_getter' : (_this) => _this.button,
    'org.w3c.dom.events.buttons_$external_prop_getter' : (_this) => _this.buttons,
    'org.w3c.dom.events.x_$external_prop_getter' : (_this) => _this.x,
    'org.w3c.dom.events.y_$external_prop_getter' : (_this) => _this.y,
    'org.w3c.dom.events.offsetX_$external_prop_getter' : (_this) => _this.offsetX,
    'org.w3c.dom.events.offsetY_$external_prop_getter' : (_this) => _this.offsetY,
    'org.w3c.dom.events.MouseEvent_$external_class_instanceof' : (x) => x instanceof MouseEvent,
    'org.w3c.dom.events.MouseEvent_$external_class_get' : () => MouseEvent,
    'org.w3c.dom.events.isComposing_$external_prop_getter_1' : (_this) => _this.isComposing,
    'org.w3c.dom.events.InputEvent_$external_class_instanceof' : (x) => x instanceof InputEvent,
    'org.w3c.dom.events.InputEvent_$external_class_get' : () => InputEvent,
    'org.w3c.dom.events.data_$external_prop_getter' : (_this) => _this.data,
    'org.w3c.dom.events.CompositionEvent_$external_class_instanceof' : (x) => x instanceof CompositionEvent,
    'org.w3c.dom.events.CompositionEvent_$external_class_get' : () => CompositionEvent,
    'org.w3c.dom.ShadowRootInit' : (mode) => ({ mode: mode }),
    'org.w3c.dom.tabIndex_$external_prop_setter' : (_this, v) => _this.tabIndex = v,
    'org.w3c.dom.click_$external_fun' : (_this, ) => _this.click(),
    'org.w3c.dom.focus_$external_fun' : (_this, ) => _this.focus(),
    'org.w3c.dom.blur_$external_fun' : (_this, ) => _this.blur(),
    'org.w3c.dom.HTMLElement_$external_class_instanceof' : (x) => x instanceof HTMLElement,
    'org.w3c.dom.HTMLElement_$external_class_get' : () => HTMLElement,
    'org.w3c.dom.location_$external_prop_getter' : (_this) => _this.location,
    'org.w3c.dom.history_$external_prop_getter' : (_this) => _this.history,
    'org.w3c.dom.navigator_$external_prop_getter' : (_this) => _this.navigator,
    'org.w3c.dom.innerWidth_$external_prop_getter' : (_this) => _this.innerWidth,
    'org.w3c.dom.innerHeight_$external_prop_getter' : (_this) => _this.innerHeight,
    'org.w3c.dom.devicePixelRatio_$external_prop_getter' : (_this) => _this.devicePixelRatio,
    'org.w3c.dom.open_$external_fun' : (_this, p0, p1, p2, isDefault0, isDefault1, isDefault2) => _this.open(isDefault0 ? undefined : p0, isDefault1 ? undefined : p1, isDefault2 ? undefined : p2, ),
    'org.w3c.dom.requestAnimationFrame_$external_fun' : (_this, p0) => _this.requestAnimationFrame(p0),
    'org.w3c.dom.matchMedia_$external_fun' : (_this, p0) => _this.matchMedia(p0),
    'org.w3c.dom.getComputedStyle_$external_fun' : (_this, p0, p1, isDefault0) => _this.getComputedStyle(p0, isDefault0 ? undefined : p1, ),
    'org.w3c.dom.width_$external_prop_getter' : (_this) => _this.width,
    'org.w3c.dom.width_$external_prop_setter' : (_this, v) => _this.width = v,
    'org.w3c.dom.height_$external_prop_getter' : (_this) => _this.height,
    'org.w3c.dom.height_$external_prop_setter' : (_this, v) => _this.height = v,
    'org.w3c.dom.getContext_$external_fun' : (_this, p0, p1) => _this.getContext(p0, ...p1),
    'org.w3c.dom.HTMLCanvasElement_$external_class_instanceof' : (x) => x instanceof HTMLCanvasElement,
    'org.w3c.dom.HTMLCanvasElement_$external_class_get' : () => HTMLCanvasElement,
    'org.w3c.dom.isConnected_$external_prop_getter' : (_this) => _this.isConnected,
    'org.w3c.dom.parentNode_$external_prop_getter' : (_this) => _this.parentNode,
    'org.w3c.dom.parentElement_$external_prop_getter' : (_this) => _this.parentElement,
    'org.w3c.dom.firstChild_$external_prop_getter' : (_this) => _this.firstChild,
    'org.w3c.dom.nextSibling_$external_prop_getter' : (_this) => _this.nextSibling,
    'org.w3c.dom.textContent_$external_prop_getter' : (_this) => _this.textContent,
    'org.w3c.dom.textContent_$external_prop_setter' : (_this, v) => _this.textContent = v,
    'org.w3c.dom.insertBefore_$external_fun' : (_this, p0, p1) => _this.insertBefore(p0, p1),
    'org.w3c.dom.appendChild_$external_fun' : (_this, p0) => _this.appendChild(p0),
    'org.w3c.dom.removeChild_$external_fun' : (_this, p0) => _this.removeChild(p0),
    'org.w3c.dom.body_$external_prop_getter' : (_this) => _this.body,
    'org.w3c.dom.activeElement_$external_prop_getter' : (_this) => _this.activeElement,
    'org.w3c.dom.onfullscreenchange_$external_prop_setter' : (_this, v) => _this.onfullscreenchange = v,
    'org.w3c.dom.__convertKotlinClosureToJsClosure_5' : (f, trampoline) => getCachedJsObject(f, (p0, p1, p2, p3, p4) => trampoline(f, p0, p1, p2, p3, p4)),
    'org.w3c.dom.onkeydown_$external_prop_setter' : (_this, v) => _this.onkeydown = v,
    'org.w3c.dom.onkeyup_$external_prop_setter' : (_this, v) => _this.onkeyup = v,
    'org.w3c.dom.fullscreenElement_$external_prop_getter' : (_this) => _this.fullscreenElement,
    'org.w3c.dom.createElement_$external_fun' : (_this, p0, p1, isDefault0) => _this.createElement(p0, isDefault0 ? undefined : p1, ),
    'org.w3c.dom.createTextNode_$external_fun' : (_this, p0) => _this.createTextNode(p0),
    'org.w3c.dom.hasFocus_$external_fun' : (_this, ) => _this.hasFocus(),
    'org.w3c.dom.getElementById_$external_fun' : (_this, p0) => _this.getElementById(p0),
    'org.w3c.dom.querySelector_$external_fun' : (_this, p0) => _this.querySelector(p0),
    'org.w3c.dom.clipboard_$external_prop_getter' : (_this) => _this.clipboard,
    'org.w3c.dom.matches_$external_prop_getter' : (_this) => _this.matches,
    'org.w3c.dom.addListener_$external_fun' : (_this, p0) => _this.addListener(p0),
    'org.w3c.dom.removeListener_$external_fun' : (_this, p0) => _this.removeListener(p0),
    'org.w3c.dom.MediaQueryList_$external_class_instanceof' : (x) => x instanceof MediaQueryList,
    'org.w3c.dom.MediaQueryList_$external_class_get' : () => MediaQueryList,
    'org.w3c.dom.protocol_$external_prop_getter' : (_this) => _this.protocol,
    'org.w3c.dom.search_$external_prop_getter' : (_this) => _this.search,
    'org.w3c.dom.hash_$external_prop_getter' : (_this) => _this.hash,
    'org.w3c.dom.dropEffect_$external_prop_setter' : (_this, v) => _this.dropEffect = v,
    'org.w3c.dom.files_$external_prop_getter' : (_this) => _this.files,
    'org.w3c.dom.setDragImage_$external_fun' : (_this, p0, p1, p2) => _this.setDragImage(p0, p1, p2),
    'org.w3c.dom.getData_$external_fun' : (_this, p0) => _this.getData(p0),
    'org.w3c.dom.setData_$external_fun' : (_this, p0, p1) => _this.setData(p0, p1),
    'org.w3c.dom.id_$external_prop_setter' : (_this, v) => _this.id = v,
    'org.w3c.dom.classList_$external_prop_getter' : (_this) => _this.classList,
    'org.w3c.dom.shadowRoot_$external_prop_getter' : (_this) => _this.shadowRoot,
    'org.w3c.dom.scrollTop_$external_prop_getter' : (_this) => _this.scrollTop,
    'org.w3c.dom.scrollTop_$external_prop_setter' : (_this, v) => _this.scrollTop = v,
    'org.w3c.dom.scrollLeft_$external_prop_getter' : (_this) => _this.scrollLeft,
    'org.w3c.dom.scrollLeft_$external_prop_setter' : (_this, v) => _this.scrollLeft = v,
    'org.w3c.dom.clientTop_$external_prop_getter' : (_this) => _this.clientTop,
    'org.w3c.dom.clientLeft_$external_prop_getter' : (_this) => _this.clientLeft,
    'org.w3c.dom.clientWidth_$external_prop_getter' : (_this) => _this.clientWidth,
    'org.w3c.dom.clientHeight_$external_prop_getter' : (_this) => _this.clientHeight,
    'org.w3c.dom.getAttribute_$external_fun' : (_this, p0) => _this.getAttribute(p0),
    'org.w3c.dom.setAttribute_$external_fun' : (_this, p0, p1) => _this.setAttribute(p0, p1),
    'org.w3c.dom.removeAttribute_$external_fun' : (_this, p0) => _this.removeAttribute(p0),
    'org.w3c.dom.hasAttribute_$external_fun' : (_this, p0) => _this.hasAttribute(p0),
    'org.w3c.dom.attachShadow_$external_fun' : (_this, p0) => _this.attachShadow(p0),
    'org.w3c.dom.getBoundingClientRect_$external_fun' : (_this, ) => _this.getBoundingClientRect(),
    'org.w3c.dom.HTMLDivElement_$external_class_instanceof' : (x) => x instanceof HTMLDivElement,
    'org.w3c.dom.HTMLDivElement_$external_class_get' : () => HTMLDivElement,
    'org.w3c.dom.HTMLTextAreaElement_$external_class_instanceof' : (x) => x instanceof HTMLTextAreaElement,
    'org.w3c.dom.HTMLTextAreaElement_$external_class_get' : () => HTMLTextAreaElement,
    'org.w3c.dom.changedTouches_$external_prop_getter' : (_this) => _this.changedTouches,
    'org.w3c.dom.TouchEvent_$external_class_instanceof' : (x) => x instanceof TouchEvent,
    'org.w3c.dom.TouchEvent_$external_class_get' : () => TouchEvent,
    'org.w3c.dom.item_$external_fun' : (_this, p0) => _this.item(p0),
    'org.w3c.dom.dataTransfer_$external_prop_getter' : (_this) => _this.dataTransfer,
    'org.w3c.dom.DragEvent_$external_class_instanceof' : (x) => x instanceof DragEvent,
    'org.w3c.dom.DragEvent_$external_class_get' : () => DragEvent,
    'org.w3c.dom.data_$external_prop_getter' : (_this) => _this.data,
    'org.w3c.dom.ImageData_$external_class_instanceof' : (x) => x instanceof ImageData,
    'org.w3c.dom.ImageData_$external_class_get' : () => ImageData,
    'org.w3c.dom.CanvasRenderingContext2D_$external_class_instanceof' : (x) => x instanceof CanvasRenderingContext2D,
    'org.w3c.dom.CanvasRenderingContext2D_$external_class_get' : () => CanvasRenderingContext2D,
    'org.w3c.dom.matches_$external_prop_getter_1' : (_this) => _this.matches,
    'org.w3c.dom.MediaQueryListEvent_$external_class_instanceof' : (x) => x instanceof MediaQueryListEvent,
    'org.w3c.dom.MediaQueryListEvent_$external_class_get' : () => MediaQueryListEvent,
    'org.w3c.dom.add_$external_fun' : (_this, p0) => _this.add(...p0),
    'org.w3c.dom.oncontextmenu_$external_prop_setter' : (_this, v) => _this.oncontextmenu = v,
    'org.w3c.dom.ondragenter_$external_prop_setter' : (_this, v) => _this.ondragenter = v,
    'org.w3c.dom.ondragover_$external_prop_setter' : (_this, v) => _this.ondragover = v,
    'org.w3c.dom.ondrop_$external_prop_setter' : (_this, v) => _this.ondrop = v,
    'org.w3c.dom.onkeydown_$external_prop_setter_1' : (_this, v) => _this.onkeydown = v,
    'org.w3c.dom.onkeyup_$external_prop_setter_1' : (_this, v) => _this.onkeyup = v,
    'org.w3c.dom.onmousedown_$external_prop_setter' : (_this, v) => _this.onmousedown = v,
    'org.w3c.dom.onmouseleave_$external_prop_setter' : (_this, v) => _this.onmouseleave = v,
    'org.w3c.dom.onmousemove_$external_prop_setter' : (_this, v) => _this.onmousemove = v,
    'org.w3c.dom.onmouseup_$external_prop_setter' : (_this, v) => _this.onmouseup = v,
    'org.w3c.dom.onwheel_$external_prop_setter' : (_this, v) => _this.onwheel = v,
    'org.w3c.dom.caches_$external_prop_getter' : (_this) => _this.caches,
    'org.w3c.dom.setTimeout_$external_fun' : (_this, p0, p1, p2, isDefault0, isDefault1) => _this.setTimeout(p0, isDefault0 ? undefined : p1, ...p2, ),
    'org.w3c.dom.createImageBitmap_$external_fun' : (_this, p0, p1, isDefault0) => _this.createImageBitmap(p0, isDefault0 ? undefined : p1, ),
    'org.w3c.dom.fetch_$external_fun' : (_this, p0, p1, isDefault0) => _this.fetch(p0, isDefault0 ? undefined : p1, ),
    'org.w3c.dom.back_$external_fun' : (_this, ) => _this.back(),
    'org.w3c.dom.pushState_$external_fun' : (_this, p0, p1, p2, isDefault0) => _this.pushState(p0, p1, isDefault0 ? undefined : p2, ),
    'org.w3c.dom.children_$external_prop_getter' : (_this) => _this.children,
    'org.w3c.dom.firstElementChild_$external_prop_getter' : (_this) => _this.firstElementChild,
    'org.w3c.dom.lastElementChild_$external_prop_getter' : (_this) => _this.lastElementChild,
    'org.w3c.dom.identifier_$external_prop_getter' : (_this) => _this.identifier,
    'org.w3c.dom.target_$external_prop_getter' : (_this) => _this.target,
    'org.w3c.dom.clientX_$external_prop_getter' : (_this) => _this.clientX,
    'org.w3c.dom.clientY_$external_prop_getter' : (_this) => _this.clientY,
    'org.w3c.dom.item_$external_fun_1' : (_this, p0) => _this.item(p0),
    'org.w3c.dom.top_$external_prop_getter' : (_this) => _this.top,
    'org.w3c.dom.right_$external_prop_getter' : (_this) => _this.right,
    'org.w3c.dom.bottom_$external_prop_getter' : (_this) => _this.bottom,
    'org.w3c.dom.left_$external_prop_getter' : (_this) => _this.left,
    'org.w3c.dom.platform_$external_prop_getter' : (_this) => _this.platform,
    'org.w3c.dom.userAgent_$external_prop_getter' : (_this) => _this.userAgent,
    'org.w3c.dom.language_$external_prop_getter' : (_this) => _this.language,
    'org.w3c.dom.nextElementSibling_$external_prop_getter' : (_this) => _this.nextElementSibling,
    'org.w3c.dom.remove_$external_fun' : (_this, ) => _this.remove(),
    'org.w3c.dom.Companion_$external_object_getInstance' : () => ({}),
    'org.w3c.dom.clearRect_$external_fun' : (_this, p0, p1, p2, p3) => _this.clearRect(p0, p1, p2, p3),
    'org.w3c.dom.drawImage_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.drawImage(p0, p1, p2, p3, p4),
    'org.w3c.dom.drawImage_$external_fun_1' : (_this, p0, p1, p2, p3, p4, p5, p6, p7, p8) => _this.drawImage(p0, p1, p2, p3, p4, p5, p6, p7, p8),
    'org.w3c.dom.getImageData_$external_fun' : (_this, p0, p1, p2, p3) => _this.getImageData(p0, p1, p2, p3),
    'org.w3c.dom.width_$external_prop_getter_1' : (_this) => _this.width,
    'org.w3c.dom.height_$external_prop_getter_1' : (_this) => _this.height,
    'org.w3c.dom.ImageBitmap_$external_class_instanceof' : (x) => x instanceof ImageBitmap,
    'org.w3c.dom.ImageBitmap_$external_class_get' : () => ImageBitmap,
    'org.w3c.dom.HTMLButtonElement_$external_class_instanceof' : (x) => x instanceof HTMLButtonElement,
    'org.w3c.dom.HTMLButtonElement_$external_class_get' : () => HTMLButtonElement,
    'org.w3c.dom.Audio_$external_fun' : (p0, isDefault0) => new Audio(isDefault0 ? undefined : p0, ),
    'org.w3c.dom.onended_$external_prop_setter' : (_this, v) => _this.onended = v,
    'org.w3c.dom.Image_$external_fun' : (p0, p1, isDefault0, isDefault1) => new Image(isDefault0 ? undefined : p0, isDefault1 ? undefined : p1, ),
    'org.w3c.dom.onerror_$external_prop_setter' : (_this, v) => _this.onerror = v,
    'org.w3c.dom.onload_$external_prop_setter' : (_this, v) => _this.onload = v,
    'org.w3c.dom.src_$external_prop_setter' : (_this, v) => _this.src = v,
    'org.w3c.dom.crossOrigin_$external_prop_setter' : (_this, v) => _this.crossOrigin = v,
    'org.w3c.dom.volume_$external_prop_setter' : (_this, v) => _this.volume = v,
    'org.w3c.dom.pointerevents.pointerId_$external_prop_getter' : (_this) => _this.pointerId,
    'org.w3c.dom.pointerevents.pressure_$external_prop_getter' : (_this) => _this.pressure,
    'org.w3c.dom.pointerevents.PointerEvent_$external_class_instanceof' : (x) => x instanceof PointerEvent,
    'org.w3c.dom.pointerevents.PointerEvent_$external_class_get' : () => PointerEvent,
    'org.w3c.fetch.status_$external_prop_getter' : (_this) => _this.status,
    'org.w3c.fetch.ok_$external_prop_getter' : (_this) => _this.ok,
    'org.w3c.fetch.statusText_$external_prop_getter' : (_this) => _this.statusText,
    'org.w3c.fetch.clone_$external_fun' : (_this, ) => _this.clone(),
    'org.w3c.fetch.arrayBuffer_$external_fun' : (_this, ) => _this.arrayBuffer(),
    'org.w3c.fetch.blob_$external_fun' : (_this, ) => _this.blob(),
    'org.w3c.fetch.Response_$external_class_instanceof' : (x) => x instanceof Response,
    'org.w3c.fetch.Response_$external_class_get' : () => Response,
    'org.w3c.files.getMethodImplForFileList' : (obj, index) => obj[index],
    'org.w3c.files.size_$external_prop_getter' : (_this) => _this.size,
    'org.w3c.files.type_$external_prop_getter' : (_this) => _this.type,
    'org.w3c.files.name_$external_prop_getter' : (_this) => _this.name,
    'org.w3c.performance.now_$external_fun' : (_this, ) => _this.now(),
    'org.w3c.performance.performance_$external_prop_getter' : (_this) => _this.performance,
    'org.w3c.workers.CacheQueryOptions_js_code' : (ignoreSearch, ignoreMethod, ignoreVary, cacheName) => ({ ignoreSearch: ignoreSearch, ignoreMethod: ignoreMethod, ignoreVary: ignoreVary, cacheName: cacheName }),
    'org.w3c.workers.match_$external_fun' : (_this, p0, p1, isDefault0) => _this.match(p0, isDefault0 ? undefined : p1, ),
    'org.w3c.workers.put_$external_fun' : (_this, p0, p1) => _this.put(p0, p1),
    'org.w3c.workers.open_$external_fun' : (_this, p0) => _this.open(p0),
    'org.w3c.workers.delete_$external_fun' : (_this, p0) => _this.delete(p0),
    'kotlinx.browser.window_$external_prop_getter' : () => window,
    'kotlinx.browser.document_$external_prop_getter' : () => document,
    'org.w3c.dom.length_$external_prop_getter' : (_this) => _this.length,
    'androidx.compose.runtime.internal.weakMap_js_code' : () => (new WeakMap()),
    'androidx.compose.runtime.internal.set_$external_fun' : (_this, p0, p1) => _this.set(p0, p1),
    'androidx.compose.runtime.internal.get_$external_fun' : (_this, p0) => _this.get(p0),
    'androidx.compose.runtime.internal.WeakRef_$external_fun' : (p0) => new WeakRef(p0),
    'androidx.compose.runtime.internal.deref_$external_fun' : (_this, ) => _this.deref(),
    'org.jetbrains.skiko.GL_$external_prop_getter' : () => _ref_Li9za2lrby5tanM_.GL,
    'org.jetbrains.skia.impl.FinalizationRegistry_$external_fun' : (p0) => new FinalizationRegistry(p0),
    'org.jetbrains.skia.impl.register_$external_fun' : (_this, p0, p1, p2) => _this.register(p0, p1, p2),
    'org.jetbrains.skia.impl.unregister_$external_fun' : (_this, p0) => _this.unregister(p0),
    'org.jetbrains.skia.impl._releaseLocalCallbackScope_$external_fun' : () => _ref_Li9za2lrby5tanM_c2tpa29BcGk._releaseLocalCallbackScope(),
    'org.jetbrains.skiko.wasm.awaitSkiko_$external_prop_getter' : () => _ref_Li9za2lrby5tanM_.awaitSkiko,
    'org.jetbrains.skiko.currentNanoTimeWindowPerformance' : () => window.performance.now() * 1000000,
    'org.jetbrains.skiko.currentGLContext' : (gl) => gl.currentContext ? gl.currentContext.GLctx : null,
    'org.jetbrains.skiko.windowRequestAnimationFrame' : (callback) => window.requestAnimationFrame(callback),
    'org.jetbrains.skiko.createContext_$external_fun' : (_this, p0, p1) => _this.createContext(p0, p1),
    'org.jetbrains.skiko.makeContextCurrent_$external_fun' : (_this, p0) => _this.makeContextCurrent(p0),
    'org.jetbrains.skiko.getNavigatorInfo' : () => navigator.userAgentData ? navigator.userAgentData.platform : navigator.platform,
    'org.jetbrains.skiko.defaultFetchInit_js_code' : () => ({}),
    'org.jetbrains.skiko.jsCatch' : function (f) { try { f(); } catch (e) { return e;}; return null; },
    'org.jetbrains.skiko.jsThrow' : (e) => { throw e; },
    'org.jetbrains.skiko.wasm.patchWebGlContext' : (canvas) => {
        if (!canvas.getContext.webGlContextPatched) {
            var oldGetContext = canvas.getContext;
            canvas.getContext = function() {
                var gl = oldGetContext.apply(this, arguments);
                if (gl && !gl.webGlContextPatched) {
                    var oldGetSupportedExtensions = gl.getSupportedExtensions;
                    if (typeof oldGetSupportedExtensions === 'function') {
                        gl.getSupportedExtensions = function() {
                            var exts = oldGetSupportedExtensions.apply(this, arguments);
                            if (exts && exts.filter) {
                                return exts.filter(function(name) {
                                    return name !== 'WEBGL_debug_renderer_info' && name !== 'WEBGL_polygon_mode';
                                });
                            }
                            return exts;
                        };
                    }
                    var oldGetExtension = gl.getExtension;
                    if (typeof oldGetExtension === 'function') {
                        gl.getExtension = function(name) {
                            if (name === 'WEBGL_debug_renderer_info' || name === 'WEBGL_polygon_mode') {
                                return null;
                            }
                            return oldGetExtension.apply(this, arguments);
                        };
                    }
                    var oldGetParameter = gl.getParameter;
                    if (typeof oldGetParameter === 'function') {
                        gl.getParameter = function(pname) {
                            // 0x9245 = UNMASKED_VENDOR_WEBGL, 0x9246 = UNMASKED_RENDERER_WEBGL;
                            // both belong to WEBGL_debug_renderer_info, so hide them to avoid the INVALID_ENUM warning
                            if (pname === 0x9245 || pname === 0x9246) {
                                return "";
                            }
                            // 0x0C02 = READ_BUFFER;
                            // hide to avoid "The READ_BUFFER attachment is multisampled" warning in Firefox
                            if (pname === 0x0C02) {
                                var fbo = oldGetParameter.apply(this, [0x8CAA]); // 0x8CAA = READ_FRAMEBUFFER_BINDING
                                return fbo ? 0x8CE0 : 0x0405; // 0x8CE0 = COLOR_ATTACHMENT0, 0x0405 = BACK
                            }
                            return oldGetParameter.apply(this, arguments);
                        };
                    }
                    gl.webGlContextPatched = true;
                }
                return gl;
            };
            canvas.getContext.webGlContextPatched = true;
        }
    },
    'org.jetbrains.skiko.wasm.contextAttributesWithDefaults' : (attr) => ({
            alpha: attr && attr.alpha != null ? attr.alpha : 1,
            depth: attr && attr.depth != null ? attr.depth : 1,
            stencil: attr && attr.stencil != null ? attr.stencil : 8,
            antialias: attr && attr.antialias != null ? attr.antialias : 0,
            premultipliedAlpha: attr && attr.premultipliedAlpha != null ? attr.premultipliedAlpha : 1,
            preserveDrawingBuffer: attr && attr.preserveDrawingBuffer != null ? attr.preserveDrawingBuffer : 0,
            powerPreference: ['default', 'low-power', 'high-performance'][
                attr && attr.powerPreference != null ? attr.powerPreference : 0
            ],
            failIfMajorPerformanceCaveat: attr && attr.failIfMajorPerformanceCaveat != null ? attr.failIfMajorPerformanceCaveat : 0,
            majorVersion: attr && attr.majorVersion != null ? attr.majorVersion : 2,
            enableExtensionsByDefault: attr && attr.enableExtensionsByDefault != null ? attr.enableExtensionsByDefault : 1,
            explicitSwapControl: attr && attr.explicitSwapControl != null ? attr.explicitSwapControl : 0,
            renderViaOffscreenBackBuffer: attr && attr.renderViaOffscreenBackBuffer != null ? attr.renderViaOffscreenBackBuffer : 0,
            desynchronized: attr && attr.desynchronized != null ? attr.desynchronized : 0,
        }),
    'androidx.lifecycle.WeakRef_$external_fun' : (p0) => new WeakRef(p0),
    'androidx.lifecycle.deref_$external_fun' : (_this, ) => _this.deref(),
    'androidx.compose.ui.text.WeakRef_$external_fun' : (p0) => new WeakRef(p0),
    'androidx.compose.ui.text.deref_$external_fun' : (_this, ) => _this.deref(),
    'androidx.compose.ui.text.intl.parseLanguageTagToIntlLocale' : (languageTag) => new Intl.Locale(languageTag),
    'androidx.compose.ui.text.intl.addLanguageChangeListener' : (listener) => { window.addEventListener('languagechange', listener) },
    'androidx.compose.ui.text.intl.getUserPreferredLanguagesAsArray' : () => window.navigator.languages,
    'androidx.compose.ui.text.intl._language_$external_prop_getter' : (_this) => _this.language,
    'androidx.compose.ui.text.intl._region_$external_prop_getter' : (_this) => _this.region,
    'androidx.compose.ui.text.intl._baseName_$external_prop_getter' : (_this) => _this.baseName,
    'androidx.compose.ui.text.FinalizationRegistry_$external_fun' : (p0) => new FinalizationRegistry(p0),
    'androidx.compose.ui.text.register_$external_fun' : (_this, p0, p1) => _this.register(p0, p1),
    'androidx.compose.ui.text.WeakRef_$external_fun_1' : (p0) => new WeakRef(p0),
    'androidx.compose.ui.text.deref_$external_fun_1' : (_this, ) => _this.deref(),
    'androidx.compose.ui.internal.weakMap_js_code' : () => (new WeakMap()),
    'androidx.compose.ui.internal.set_$external_fun' : (_this, p0, p1) => _this.set(p0, p1),
    'androidx.compose.ui.internal.get_$external_fun' : (_this, p0) => _this.get(p0),
    'androidx.compose.ui.platform.createClipboardItemWithPlainText' : (text) => [new ClipboardItem({'text/plain': new Blob([text], { type: 'text/plain' })})],
    'androidx.compose.ui.platform.emptyClipboardItems' : () => [new ClipboardItem({'text/plain': new Blob([''], { type: 'text/plain' })})],
    'androidx.compose.ui.platform.invalidClipboardItems' : () => [],
    'androidx.compose.ui.platform.warn' : (text) => { console.warn(text) },
    'androidx.compose.ui.events.withSignal' : (signal) => ({signal: signal}),
    'androidx.compose.ui.events.withSignalAndPassive' : (signal, passive) => ({signal: signal, passive: passive}),
    'androidx.compose.ui.events.AbortController_$external_fun' : () => new AbortController(),
    'androidx.compose.ui.events.signal_$external_prop_getter' : (_this) => _this.signal,
    'androidx.compose.ui.events.abort_$external_fun' : (_this, ) => _this.abort(),
    'androidx.compose.ui.internal.focusExt' : (element, _preventScroll) => element.focus({ preventScroll: _preventScroll }),
    'androidx.compose.ui.node.WeakRef_$external_fun' : (p0) => new WeakRef(p0),
    'androidx.compose.ui.node.deref_$external_fun' : (_this, ) => _this.deref(),
    'androidx.compose.ui.platform.setBackingInputBox' : (container, left, top, width, height) => { 
        container.style.setProperty("--compose-internal-web-backing-input-left", left);
        container.style.setProperty("--compose-internal-web-backing-input-top", top);
        container.style.setProperty("--compose-internal-web-backing-input-width", width);
        container.style.setProperty("--compose-internal-web-backing-input-height", height)
     },
    'androidx.compose.ui.platform.isVibrationSupported' : () => 
            typeof window !== 'undefined' &&
            window.navigator != null &&
            typeof window.navigator.vibrate === 'function'
        ,
    'androidx.compose.ui.platform.vibrate' : (pattern) => { window.navigator.vibrate(pattern) },
    'androidx.compose.ui.platform.getSelectionRange' : (element) => {
            var selection = window.getSelection();
            if (selection == null) return null;
            var root = element.getRootNode();
            if (root == null) return null;

            if (typeof selection.getComposedRanges === 'function') {
                try {
                    // The modern standard approach
                    var composedRanges = selection.getComposedRanges({ shadowRoots: [root] });
                    if (composedRanges.length > 0) {
                        return composedRanges[0];
                    }
                    return null;
                } catch (e) {
                    // Fallback for early Safari 17 point-releases
                    var composedRanges = selection.getComposedRanges(root);
                    if (composedRanges.length > 0) {
                        return composedRanges[0];
                    }
                    return null;
                }
            }

            if (typeof root.getSelection === 'function') {
                var rootSelection = root.getSelection();
                if (rootSelection == null) return [0, 0];
                if (rootSelection.rangeCount > 0) {
                    return rootSelection.getRangeAt(0);
                }
                return null;
            }

            if (selection.rangeCount > 0) {
                return selection.getRangeAt(0);
            }
            return null;
        },
    'androidx.compose.ui.platform.computeSelectionOffset' : (container, offset) => {          
        // container.nodeType stands for textNodes                   
        if (container.nodeType == 3) return offset;
        var chars = 0;
        var n = Math.min(offset, container.childNodes.length);
        for (var i = 0; i < n; i++) {
            var c = container.childNodes[i];
            chars += (c.nodeType == 3)
                ? c.nodeValue.length
                : ((c.textContent && c.textContent.length) || 0);
        }
        return chars;
        },
    'androidx.compose.ui.platform.isTypedEvent' : (evt) => !evt.metaKey && !evt.ctrlKey && evt.key.charAt(0) === evt.key,
    'androidx.compose.ui.platform.data_$external_prop_getter' : (_this) => _this.data,
    'androidx.compose.ui.platform.inputType_$external_prop_getter' : (_this) => _this.inputType,
    'androidx.compose.ui.platform.firstRange_$external_prop_getter' : (_this) => _this.firstRange,
    'androidx.compose.ui.platform.firstRange_$external_prop_setter' : (_this, v) => _this.firstRange = v,
    'androidx.compose.ui.platform.getTargetRanges_$external_fun' : (_this, ) => _this.getTargetRanges(),
    'androidx.compose.ui.platform.startContainer_$external_prop_getter' : (_this) => _this.startContainer,
    'androidx.compose.ui.platform.startOffset_$external_prop_getter' : (_this) => _this.startOffset,
    'androidx.compose.ui.platform.endContainer_$external_prop_getter' : (_this) => _this.endContainer,
    'androidx.compose.ui.platform.endOffset_$external_prop_getter' : (_this) => _this.endOffset,
    'androidx.compose.ui.platform.activeElement_$external_prop_getter' : (_this) => _this.activeElement,
    'androidx.compose.ui.platform.getRootNode_$external_fun' : (_this, ) => _this.getRootNode(),
    'androidx.compose.ui.platform.setBaseAndExtent_$external_fun' : (_this, p0, p1, p2, p3) => _this.setBaseAndExtent(p0, p1, p2, p3),
    'androidx.compose.ui.platform.getSelection_$external_fun' : (_this, ) => _this.getSelection(),
    'androidx.compose.ui.platform.getW3CClipboard' : () => window.navigator.clipboard,
    'androidx.compose.ui.platform.isSecureContext' : () => window.isSecureContext === true,
    'androidx.compose.ui.platform.isFullClipboardApiSupported' : () => Boolean(
            window.navigator.clipboard && 
            window.navigator.clipboard.write && 
            window.navigator.clipboard.read && 
            typeof(ClipboardItem) !== 'undefined'
            )
        ,
    'androidx.compose.ui.platform.isFallbackWriteTextApiAvailable' : () => Boolean(window.navigator.clipboard && window.navigator.clipboard.writeText),
    'androidx.compose.ui.platform.types_$external_prop_getter' : (_this) => _this.types,
    'androidx.compose.ui.platform.getType_$external_fun' : (_this, p0) => _this.getType(p0),
    'androidx.compose.ui.platform.read_$external_fun' : (_this, ) => _this.read(),
    'androidx.compose.ui.platform.write_$external_fun' : (_this, p0) => _this.write(p0),
    'androidx.compose.ui.platform.writeText_$external_fun' : (_this, p0) => _this.writeText(p0),
    'androidx.compose.ui.platform.W3CTemporaryClipboard_$external_class_instanceof' : (x) => x instanceof Clipboard,
    'androidx.compose.ui.platform.W3CTemporaryClipboard_$external_class_get' : () => Clipboard,
    'androidx.compose.ui.platform.isSchedulerApiSupported' : () => Boolean('scheduler' in window),
    'androidx.compose.ui.platform.schedulerPostTask' : (block) => scheduler.postTask(block, { priority: 'user-blocking',}),
    'androidx.compose.ui.platform.isIdleApiSupported' : () => Boolean('requestIdleCallback' in window),
    'androidx.compose.ui.platform.requestIdleCallback' : (callback) => window.requestIdleCallback(callback),
    'androidx.compose.ui.platform.cancelIdleCallback' : (handle) => { window.cancelIdleCallback(handle) },
    'androidx.compose.ui.platform.timeRemaining_$external_fun' : (_this, ) => _this.timeRemaining(),
    'androidx.compose.ui.platform.didTimeout_$external_prop_getter' : (_this) => _this.didTimeout,
    'androidx.compose.ui.platform.isFullWakeLockApiSupported' : () => Boolean(
            window.navigator.wakeLock && 
            typeof(WakeLockSentinel) !== 'undefined'
            )
        ,
    'androidx.compose.ui.platform.hasVirtualKeyboard' : () => ('virtualKeyboard' in navigator),
    'androidx.compose.ui.platform.installSafeAreaCssProperties' : () => (function() {
            let s = document.documentElement.style;
            s.setProperty('--cmp-safe-top', 'env(safe-area-inset-top, 0px)');
            s.setProperty('--cmp-safe-right', 'env(safe-area-inset-right, 0px)');
            s.setProperty('--cmp-safe-bottom', 'env(safe-area-inset-bottom, 0px)');
            s.setProperty('--cmp-safe-left', 'env(safe-area-inset-left, 0px)');
        })(),
    'androidx.compose.ui.platform.enableVirtualKeyboardOverlay' : () => (navigator.virtualKeyboard.overlaysContent = true),
    'androidx.compose.ui.platform.getVirtualKeyboard' : () => navigator.virtualKeyboard,
    'androidx.compose.ui.platform.getVisualViewport' : () => (window.visualViewport || null),
    'androidx.compose.ui.platform.readCssVarLeft' : () => (parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--cmp-safe-left')) || 0),
    'androidx.compose.ui.platform.readCssVarTop' : () => (parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--cmp-safe-top')) || 0),
    'androidx.compose.ui.platform.readCssVarRight' : () => (parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--cmp-safe-right')) || 0),
    'androidx.compose.ui.platform.readCssVarBottom' : () => (parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--cmp-safe-bottom')) || 0),
    'androidx.compose.ui.platform.readVirtualKeyboardHeight' : () => (navigator.virtualKeyboard.boundingRect.height || 0),
    'androidx.compose.ui.platform.readVisualViewportImeHeight' : () => (function() {
        let vv = window.visualViewport;
        if (!vv) return 0;
        return Math.max(0, window.innerHeight - vv.height - vv.offsetTop);
    })(),
    'androidx.compose.ui.platform.accessibility.setA11YAriaRole' : (element, ariaRoleId) => { 
            var roleValue = "";
            switch (ariaRoleId) {
                case 0: // Role.Button
                    roleValue = "button";
                    break;
                case 1: // Role.Checkbox
                    roleValue = "checkbox";
                    break;
                case 2: // Role.Switch
                    roleValue = "switch";
                    break;
                case 3: // Role.RadioButton
                    roleValue = "radio";
                    break;
                case 4: // Role.Tab
                    roleValue = "tab";
                    break;
                case 5: // Role.Image
                    roleValue = "img";
                    break;
                case 6: // Role.DropdownList
                    roleValue = "menu";
                    break;
                case 7: // heading https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/heading_role
                    roleValue = "heading";
                    break;
                case 8: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/textbox_role
                    roleValue = "textbox";
                    break;
                case 9: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/list_role
                    roleValue = "list";
                    break;
                case 10: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/grid_role
                    roleValue = "grid";
                    break;
                case 11: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/dialog_role
                    roleValue = "dialog";
                    break;
                case 12: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/link_role
                    roleValue = "link";
                    break;
                case 13: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/progressbar_role
                    roleValue = "progressbar";
                    break;
                case 14: // https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Roles/slider_role
                    roleValue = "slider";
                    break;
                default:
                    break;
            }
            if (roleValue.length > 0) { 
                element.setAttribute("role", roleValue);
            } else {
                element.removeAttribute("role");
            }
         },
    'androidx.compose.ui.platform.accessibility.setSizeAndPosition' : (element, left, top, width, height) => { 
           const leftValue = "" + left + "px";
           const topValue = "" + top + "px";
           const widthValue = "" + width + "px";
           const heightValue = "" + height + "px";

           if (element.style.left !== leftValue) {
               element.style.left = leftValue;
           }
           if (element.style.top !== topValue) {
               element.style.top = topValue;
           }
           if (element.style.width !== widthValue) {
               element.style.width = widthValue;
           }
           if (element.style.height !== heightValue) {
               element.style.height = heightValue;
           }
         },
    'androidx.compose.ui.platform.accessibility.removeAllChildrenOf' : (element) => { element.replaceChildren() },
    'androidx.compose.ui.platform.accessibility.toggleAttribute_$external_fun' : (_this, p0, p1) => _this.toggleAttribute(p0, p1),
    'androidx.compose.ui.platform.accessibility.setScrollContainerStyle' : (element, horizontal, vertical) => { 
            element.style.overflowX = horizontal ? "scroll" : "hidden";
            element.style.overflowY = vertical ? "scroll" : "hidden";
            element.style.scrollbarWidth = "none";
             },
    'androidx.compose.ui.platform.accessibility.resetScrollContainerStyle' : (element) => { 
            element.style.overflowX = "";
            element.style.overflowY = "";
            element.style.scrollbarWidth = "";
             },
    'androidx.compose.ui.window.clearNodeChildren' : (node) => 
            {
                if (node.hasChildNodes()) node.replaceChildren();
            }
        ,
    'androidx.compose.ui.window.isWebGL2Supported' : () => !!document.createElement('canvas').getContext('webgl2'),
    'androidx.compose.ui.window.documentIsVisible' : () => document.visibilityState === 'visible',
    'androidx.compose.ui.window.checkViewportFitCover' : () => (function() {
            let meta = document.querySelector('meta[name=viewport]');
            let content = meta ? (meta.getAttribute('content') || '') : '';
            if (!content.includes('viewport-fit=cover')) {
                console.warn(
                    "[ComposeWeb] enableBrowserWindowInsets is set to true, but " +
                    "'viewport-fit=cover' is not found in the viewport meta tag. " +
                    "Safe area insets will be zero. Add viewport-fit=cover to your viewport meta tag: " +
                    "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">"
                );
            }
        })(),
    'androidx.compose.ui.window.getVisualViewportScale' : () => window.visualViewport.scale,
    'androidx.compose.ui.window.isTouchEvent' : (event) => event.pointerType === 'touch',
    'androidx.compose.ui.window.releasePointerCapture' : (target, pointerId) => { try { target.releasePointerCapture(pointerId) } catch (e) {} },
    'androidx.compose.ui.window.isMouseEvent' : (event) => event.pointerType === 'mouse',
    'androidx.compose.ui.window.setPointerCapture' : (target, pointerId) => { try { target.setPointerCapture(pointerId) } catch (e) {} },
    'androidx.compose.ui.window.getCoalescedEvents' : (pointerEvent) => pointerEvent.getCoalescedEvents ? pointerEvent.getCoalescedEvents() : [],
    'androidx.compose.ui.window.composeComponentElementCtor' : (weakMap) => 
        (() => {
            class ComposeComponentElement extends HTMLElement {
                disconnectedCallback() {
                    const cb = weakMap.get(this);
                    if (cb) cb();
                }
            }
            return ComposeComponentElement;
        })()
    ,
    'androidx.compose.ui.window.clientXOf' : (event) => event.clientX,
    'androidx.compose.ui.window.clientYOf' : (event) => event.clientY,
    'androidx.compose.ui.window.getPointerEventCode' : (event) => {
            switch (event.type) {
              case 'pointerdown':
                return 1; // PointerEventType.Press
              case 'pointerup':
                return 2; // PointerEventType.Release
              case 'pointermove':
                return 3; // PointerEventType.Move
              case 'pointerenter':
                return 4; //PointerEventType.Enter
              case 'pointerleave':
                return 5; //PointerEventType.Exit
              default:
                return 0; // PointerEventType.Unknown
            } 
        },
    'androidx.compose.ui.window.getVisualViewport' : () => window.visualViewport,
    'androidx.compose.ui.window.activeElement_$external_prop_getter' : (_this) => _this.activeElement,
    'androidx.compose.ui.window.WeakMap_$external_fun' : () => new WeakMap(),
    'androidx.compose.ui.window.set_$external_fun' : (_this, p0, p1) => _this.set(p0, p1),
    'androidx.compose.ui.window.delete_$external_fun' : (_this, p0) => _this.delete(p0),
    'androidx.compose.ui.window.get_$external_fun' : (_this, p0) => _this.get(p0),
    'androidx.compose.ui.window.define_$external_fun' : (_this, p0, p1) => _this.define(p0, p1),
    'androidx.compose.ui.window.customElements_$external_prop_getter' : () => customElements,
    'androidx.compose.ui.window.ResizeObserver_$external_fun' : (p0) => new ResizeObserver(p0),
    'androidx.compose.ui.window.observe_$external_fun' : (_this, p0) => _this.observe(p0),
    'androidx.compose.ui.window.disconnect_$external_fun' : (_this, ) => _this.disconnect(),
    'androidx.compose.ui.window.isMatchMediaSupported' : () => window.matchMedia != undefined,
    'androidx.compose.foundation.internal.isClipboardWriteSupported' : () => Boolean(window.navigator.clipboard && (window.navigator.clipboard.write || window.navigator.clipboard.writeText)),
    'androidx.compose.foundation.internal.isClipboardReadSupported' : () => Boolean(window.navigator.clipboard && window.navigator.clipboard.read),
    'androidx.compose.foundation.internal.getTextFromBlob' : (blob) => blob.text(),
    'androidx.compose.foundation.internal.doesJsArrayContainValue' : (jsArray, value) => jsArray.includes(value),
    'androidx.compose.foundation.text.EventListener' : (handler) => (event) => { handler(event) },
    'androidx.compose.foundation.gestures.legacyWheelDeltaX' : (event) => (event.wheelDeltaX == null) ? NaN : event.wheelDeltaX,
    'androidx.compose.foundation.gestures.legacyWheelDeltaY' : (event) => (event.wheelDeltaY == null) ? NaN : event.wheelDeltaY,
    'com.isycat.compose.ditto.platform' : () => navigator.platform || '',
    'com.isycat.compose.ditto.readClipboard' : (then) => { const board = navigator.clipboard; if (board && board.readText) board.readText().then((text) => then(text), () => then(null)); else then(null); },
    'dittocad.kernel.geometry.weakRefTo' : (target) => new WeakRef(target),
    'dittocad.kernel.geometry.heldBy' : (reference) => reference.deref() ?? null,
    'dittocad.viewport.weakRefTo' : (target) => new WeakRef(target),
    'dittocad.viewport.heldBy' : (reference) => reference.deref() ?? null,
    'toolkit.appshell.keys.navigatorPlatform' : () => globalThis.navigator ? globalThis.navigator.platform : '',
    'org.jetbrains.compose.resources.jsExportBlobAsArrayBuffer' : (blob) => blob.arrayBuffer(),
    'org.jetbrains.compose.resources.copyArrayBufferToWasmMemory' : (wasmMemory, ab, ptr) => {
          const data = new Uint8Array(ab);
          new Uint8Array(wasmMemory.buffer).set(data, ptr);
    },
    'org.jetbrains.compose.resources.jsFetchWithSignal' : (url, signal) => window.fetch(url, { signal }),
    'org.jetbrains.compose.resources.AbortController_$external_fun' : () => new AbortController(),
    'org.jetbrains.compose.resources.signal_$external_prop_getter' : (_this) => _this.signal,
    'org.jetbrains.compose.resources.abort_$external_fun' : (_this, ) => _this.abort(),
    'org.jetbrains.compose.resources.supportsCacheApi' : () => Boolean(window.caches),
    'com.isycat.compose.ui.lastWheelNotches' : () => globalThis.composeLibWheel ?? 0,
    'com.isycat.compose.ui.listenForWheelNotches' : () => {
            if (globalThis.composeLibWheel !== undefined) return;
            globalThis.composeLibWheel = 0;
            window.addEventListener('wheel', (e) => {
                const perNotch = e.deltaMode === 1 ? 3 : e.deltaMode === 2 ? 1 : 100;
                globalThis.composeLibWheel = Math.max(-1, Math.min(1, e.deltaY / perNotch));
            }, { capture: true, passive: true });
        },
    'com.isycat.compose.web.fetchBytes' : (url) => fetch(url).then((r) => {
            if (!r.ok) throw new Error('The web address answered ' + r.status);
            return r.arrayBuffer();
        }).then((b) => new Int8Array(b)),
    'com.isycat.compose.web.storageGet' : (key) => window.localStorage.getItem(key),
    'com.isycat.compose.web.storageRemove' : (key) => window.localStorage.removeItem(key),
    'com.isycat.compose.web.storageSet' : (key, value) => window.localStorage.setItem(key, value),
    'com.isycat.compose.web.pickFiles' : (accept, multiple) => new Promise((resolve) => {
            const input = document.createElement('input');
            input.type = 'file';
            if (accept) input.accept = accept;
            input.multiple = multiple;
            input.style.display = 'none';
            document.body.appendChild(input);
            const done = (files) => { input.remove(); resolve(files); };
            input.addEventListener('change', () => done(input.files ? Array.from(input.files) : []));
            input.addEventListener('cancel', () => done([]));
            input.click();
        }),
    'com.isycat.compose.web.length' : (array) => array.length,
    'com.isycat.compose.web.item' : (array, i) => array[i],
    'com.isycat.compose.web.fileName' : (file) => file.name,
    'com.isycat.compose.web.readFile' : (file) => file.arrayBuffer().then((b) => new Int8Array(b)),
    'com.isycat.compose.web.downloadBlob' : (name, bytes, mime) => {
            const url = URL.createObjectURL(new Blob([bytes], { type: mime }));
            const a = document.createElement('a');
            a.href = url;
            a.download = name;
            a.style.display = 'none';
            document.body.appendChild(a);
            a.click();
            a.remove();
            setTimeout(() => URL.revokeObjectURL(url), 60000);
        },
    'com.isycat.compose.web.byteAt' : (array, i) => array[i],
    'com.isycat.compose.web.newInt8Array' : (size) => new Int8Array(size),
    'com.isycat.compose.web.setByte' : (array, i, b) => { array[i] = b; },
    'com.isycat.compose.web.focusCanvasOnPress' : () => {
            if (globalThis.composeLibFocusingPresses) return;
            globalThis.composeLibFocusingPresses = true;
            window.addEventListener('pointerdown', (e) => {
                const canvas = e.composedPath().find((node) => node instanceof HTMLCanvasElement);
                if (canvas && canvas.getRootNode().activeElement !== canvas) canvas.focus({ preventScroll: true });
            }, { capture: true });
        },
    'toolkit.files.storageRoot' : () => navigator.storage.getDirectory(),
    'toolkit.files.moveEntry' : (root, path, toPath) => (() => {
            const move = async (from, name, to, newName) => {
                let handle = null;
                for await (const [n, h] of from.entries()) if (n === name) handle = h;
                if (handle === null) return null;
                if (handle.kind === "file") { await handle.move(to, newName); return true; }
                const made = await to.getDirectoryHandle(newName, { create: true });
                const names = [];
                for await (const n of handle.keys()) names.push(n);
                for (const n of names) await move(handle, n, made, n);
                await from.removeEntry(name);
                return true;
            };
            return navigator.locks.request("toolkit-files move", async () => {
                const names = path.split('/'), toNames = toPath.split('/');
                const name = names.pop(), newName = toNames.pop();
                let from = root, to = root;
                for (const n of names) from = await from.getDirectoryHandle(n);
                for (const n of toNames) to = await to.getDirectoryHandle(n, { create: true });
                return move(from, name, to, newName);
            });
        })(),
    'toolkit.files.resolved' : (value) => Promise.resolve(value),
    'toolkit.files.entryName' : (entry) => entry.name,
    'toolkit.files.allowed' : (handle) => (async () => {
            if (!handle.queryPermission) return 'granted';
            const now = await handle.queryPermission({ mode: 'readwrite' });
            return now === 'granted' ? now : handle.requestPermission({ mode: 'readwrite' });
        })(),
    'toolkit.files.text' : (value) => String(value),
    'toolkit.files.isThere' : (handle) => (async () => {
            try { for await (const _ of handle.keys()) break; return true; }
            catch (e) { if (e.name === 'NotFoundError') return false; throw e; }
        })(),
    'toolkit.files.allowedNow' : (handle) => handle.queryPermission ? handle.queryPermission({ mode: 'readwrite' }) : Promise.resolve('granted'),
    'toolkit.files.within' : (directory, other) => directory.resolve(other).then(names => names === null ? null : names.join('/')),
    'toolkit.files.realNames' : (root, path) => (async () => {
            const same = (name) => name.normalize('NFC').toLowerCase();
            const names = path.split('/').filter(n => n.length > 0);
            const real = [];
            let at = root;
            for (let i = 0; i < names.length; i++) {
                const name = names[i];
                let handle;
                try {
                    try { handle = await at.getFileHandle(name); }
                    catch (e) { if (e.name !== 'TypeMismatchError') throw e; handle = await at.getDirectoryHandle(name); }
                } catch (e) { if (e.name === 'NotFoundError') return null; throw e; }
                let listed = null;
                for await (const n of at.keys()) {
                    if (n === name) { listed = n; break; }
                    if (same(n) === same(name)) listed = n;
                }
                if (listed === null) throw new Error('the directory does not list it');
                real.push(listed);
                if (i < names.length - 1) { if (handle.kind !== 'directory') return null; at = handle; }
            }
            return real.join('/');
        })(),
    'toolkit.files.fileBytes' : (root, path, from, length) => (async () => {
            const names = path.split('/');
            const file = names.pop();
            let at = root;
            for (const name of names) at = await at.getDirectoryHandle(name);
            const handle = await at.getFileHandle(file);
            for (let tried = 1; ; tried++) {
                try {
                    const whole = await handle.getFile();
                    const part = length < 0 ? whole : whole.slice(from, from + length);
                    return new Uint8Array(await part.arrayBuffer());
                } catch (e) { if (tried === 3 || e.name !== 'NotReadableError') throw e; }
            }
        })(),
    'toolkit.files.newBytes' : (size) => new Uint8Array(size),
    'toolkit.files.setByte' : (bytes, index, value) => bytes[index] = value,
    'toolkit.files.writeWhole' : (root, path, bytes) => (async () => {
            const names = path.split('/');
            const file = names.pop();
            let at = root;
            for (const name of names) at = await at.getDirectoryHandle(name, { create: true });
            let handle, made = false;
            try { handle = await at.getFileHandle(file); }
            catch (e) {
                if (e.name !== 'NotFoundError') throw e;
                handle = await at.getFileHandle(file, { create: true });
                made = true;
            }
            let stream = null;
            try {
                stream = await handle.createWritable();
                await stream.write(bytes);
                await stream.close();
            } catch (e) {
                if (stream !== null) await stream.abort().catch(() => {});
                if (made) try { if ((await handle.getFile()).size === 0) await at.removeEntry(file); } catch (_) {}
                throw e;
            }
            return null;
        })(),
    'toolkit.files.entryIsDirectory' : (entry) => entry.directory,
    'toolkit.files.listEntries' : (root, path) => (async () => {
            let at = root;
            for (const name of path.split('/')) if (name.length > 0) at = await at.getDirectoryHandle(name);
            const list = [];
            let asked = [];
            const answered = async () => { for (const e of await Promise.all(asked)) if (e !== null) list.push(e); asked = []; };
            for await (const [n, h] of at.entries()) {
                if (h.kind === 'file') asked.push(h.getFile().then(
                    f => ({ name: n, directory: false, size: f.size, modified: f.lastModified }),
                    e => e.name === 'NotFoundError' ? null : { name: n, directory: false, size: 0, modified: 0 }));
                else list.push({ name: n, directory: true, size: 0, modified: 0 });
                if (asked.length === 64) await answered();
            }
            await answered();
            return list;
        })(),
    'toolkit.files.entrySize' : (entry) => entry.size,
    'toolkit.files.entryModified' : (entry) => entry.modified,
    'toolkit.files.makeDirectory' : (root, path) => (async () => {
            let at = root;
            for (const name of path.split('/')) if (name.length > 0) at = await at.getDirectoryHandle(name, { create: true });
            return null;
        })(),
    'toolkit.files.removeEntry' : (root, path) => (async () => {
            const names = path.split('/');
            const name = names.pop();
            try {
                let at = root;
                for (const n of names) at = await at.getDirectoryHandle(n);
                await at.removeEntry(name);
            } catch (e) { if (e.name !== 'NotFoundError' && e.name !== 'TypeMismatchError') throw e; }
            return null;
        })(),
    'toolkit.files.openAppending' : (root, path) => (() => {
            const names = path.split('/').filter(n => n.length > 0);
            const file = names.pop();
            const writer = { pending: '', busy: false, ended: false };
            writer.handle = root.then(async (root) => {
                let directory = root;
                for (const name of names) directory = await directory.getDirectoryHandle(name, { create: true });
                return directory.getFileHandle(file, { create: true });
            });
            writer.pump = () => {
                if (writer.busy || writer.ended || writer.pending.length === 0) return;
                const text = writer.pending;
                writer.pending = '';
                writer.busy = true;
                writer.handle.then(async (handle) => {
                    const size = (await handle.getFile()).size;
                    const stream = await handle.createWritable({ keepExistingData: true });
                    await stream.write({ type: 'write', position: size, data: text });
                    await stream.close();
                }).then(() => { writer.busy = false; writer.pump(); }, () => { writer.ended = true; });
            };
            return writer;
        })(),
    'toolkit.files.appendText' : (writer, text) => void (writer.ended || writer.closed || (writer.pending += text, writer.pump())),
    'toolkit.files.lookUp' : (root, path) => (async () => {
            const names = path.split('/').filter(n => n.length > 0);
            const name = names.pop();
            const directory = { directory: true, size: 0, modified: 0 };
            if (name === undefined) return directory;
            try {
                let at = root;
                for (const n of names) at = await at.getDirectoryHandle(n);
                let handle;
                try { handle = await at.getFileHandle(name); }
                catch (e) {
                    if (e.name !== 'TypeMismatchError') throw e;
                    await at.getDirectoryHandle(name);
                    return directory;
                }
                const file = await handle.getFile();
                return { directory: false, size: file.size, modified: file.lastModified };
            } catch (e) {
                // Nothing there: no such name, a file where a directory would be, or a name the browser lets no file have.
                if (e.name === 'NotFoundError' || e.name === 'TypeMismatchError' || e.name === 'TypeError') return null;
                throw e;
            }
        })(),
    'toolkit.files.settled' : (promise) => promise.then(value => ({ value: value }), e => ({ name: (e && e.name) || 'Error', message: (e && e.message) || String(e) })),
    'toolkit.files.refusalName' : (answer) => answer.name === undefined ? null : answer.name,
    'toolkit.files.answerValue' : (answer) => answer.value === undefined ? null : answer.value,
    'toolkit.files.refusalMessage' : (answer) => answer.message,
    'toolkit.files.truth' : (value) => value === true,
    'toolkit.files.byteLength' : (bytes) => bytes.length,
    'toolkit.files.byteAt' : (bytes, index) => bytes[index],
    'toolkit.files.keptHandles' : () => new Promise((resolve, reject) => {
            const opening = indexedDB.open('toolkit-files', 1);
            opening.onupgradeneeded = () => opening.result.createObjectStore('directories', { keyPath: 'name' });
            opening.onerror = () => reject(opening.error);
            opening.onsuccess = () => {
                const database = opening.result;
                const all = database.transaction('directories').objectStore('directories').getAll();
                all.onsuccess = () => { database.close(); resolve(all.result.sort((a, b) => a.used - b.used)); };
                all.onerror = () => { database.close(); reject(all.error); };
            };
        }),
    'toolkit.files.keptName' : (kept) => kept.name,
    'toolkit.files.keptHandle' : (kept) => kept.handle,
    'toolkit.files.keepHandle' : (name, handle, most) => new Promise((resolve, reject) => {
            const opening = indexedDB.open('toolkit-files', 1);
            opening.onupgradeneeded = () => opening.result.createObjectStore('directories', { keyPath: 'name' });
            opening.onerror = () => reject(opening.error);
            opening.onsuccess = () => {
                const database = opening.result;
                const change = database.transaction('directories', 'readwrite');
                const store = change.objectStore('directories');
                store.put({ name: name, handle: handle, used: Date.now() });
                const all = store.getAll();
                all.onsuccess = () => { for (const old of all.result.sort((a, b) => b.used - a.used).slice(most)) store.delete(old.name); };
                change.oncomplete = () => { database.close(); resolve(null); };
                change.onerror = change.onabort = () => { database.close(); reject(change.error); };
            };
        }),
    'toolkit.files.storageGet' : (key) => globalThis.localStorage ? globalThis.localStorage.getItem(key) : null,
    'toolkit.files.storageSet' : (key, value) => globalThis.localStorage && globalThis.localStorage.setItem(key, value),
    'toolkit.ui.saysAltGraph' : (event) => !navigator.platform.startsWith('Mac') && (event.key === 'AltGraph' || event.getModifierState('AltGraph')),
    'toolkit.ui.typedBeside' : (event, canvas) => {
        const at = event.composedPath()[0];
        return !!at && !!at.classList && at.classList.contains('compose-backing-field') && at.getRootNode() === canvas.getRootNode();
    },
    'toolkit.ui.altWithCharacter' : (event) => {
        if (event.type !== 'keydown' || !event.altKey || event.ctrlKey || event.metaKey || event.isComposing) return false;
        if (event.key.charAt(0) !== event.key || event.getModifierState('AltGraph')) return false;
        if (/^(Mac|iP)/.test(navigator.platform) || /Android/.test(navigator.userAgent)) return false;
        return !(navigator.platform.startsWith('Win') && /^Numpad[0-9]$/.test(event.code));
    },
    'toolkit.ui.isModifier' : (event) => ['Alt', 'Shift', 'Control', 'Meta', 'AltGraph'].includes(event.key),
    'toolkit.ui.keepCaretsWithin' : () => {
        const selection = window.getSelection();
        if (Object.hasOwn(selection, 'setBaseAndExtent')) return;
        const typedInto = (node) => node && node.nodeType === 3 && node.parentElement && node.parentElement.classList.contains('compose-backing-field');
        selection.setBaseAndExtent = function (from, start, to, end) {
            if (typedInto(from)) start = Math.min(start, from.length);
            if (typedInto(to)) end = Math.min(end, to.length);
            return Selection.prototype.setBaseAndExtent.call(this, from, start, to, end);
        };
    },
    'toolkit.ui.typedInto' : (event) => {
        const at = event.composedPath()[0];
        return at && at.classList && at.classList.contains('compose-backing-field') ? at : null;
    },
    'toolkit.ui.putCaret' : (element, from, to) => {
        const text = element.firstChild;
        if (text) window.getSelection().setBaseAndExtent(text, from, text, to); else window.getSelection().setBaseAndExtent(element, 0, element, 0);
    },
    'toolkit.ui.newBytes' : (size) => new Int8Array(size),
    'toolkit.ui.later' : (task) => setTimeout(task, 0),
    'toolkit.ui.intoMemory' : (memory, from, at, address, length) => new Uint8Array(memory.buffer, address, length).set(new Uint8Array(from.buffer, from.byteOffset + at, length)),
    'toolkit.ui.fromMemory' : (memory, into, at, address, length) => new Uint8Array(into.buffer, into.byteOffset + at, length).set(new Uint8Array(memory.buffer, address, length)),
    'com.isycat.editormodule.dateNow' : () => Date.now(),
    'com.isycat.editormodule.consoleError' : (line) => console.error(line),
    'com.isycat.editormodule.dateField' : (millis, field) => (() => { const d = new Date(millis); return [d.getFullYear(), d.getMonth(), d.getDate(), d.getHours(), d.getMinutes(), d.getSeconds()][field]; })(),
    'toolkit.appshell.navigatorLanguage' : () => navigator.language,
    'com.isycat.editormodule.host.startDownload' : (name, bytes) => {
            const address = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }));
            const link = document.createElement('a');
            link.href = address;
            link.download = name;
            link.style.display = 'none';
            document.body.appendChild(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(address), 60000);
        },
    'com.isycat.editormodule.host.randomName' : () => 'tab-' + crypto.randomUUID(),
    'com.isycat.editormodule.host.holdLock' : (name) => { navigator.locks.request(name, () => new Promise(() => {})); },
    'com.isycat.editormodule.host.heldLocks' : () => navigator.locks.query().then(s => s.held.map(l => l.name)),
    'co.touchlab.kermit.consoleError' : (output) => console.error(output),
    'co.touchlab.kermit.consoleWarn' : (output) => console.warn(output),
    'co.touchlab.kermit.consoleInfo' : (output) => console.info(output),
    'co.touchlab.kermit.consoleLog' : (output) => console.log(output),
    'dittocad.ui.startWorker' : (url, onAnswer) => {
            const worker = new Worker(url, { type: 'module' });
            // Requests wait until the worker says it is ready: one posted while its module loads would be lost.
            const waiting = [];
            let ready = false;
            worker.onmessage = (event) => {
                if (event.data === 'ready') {
                    ready = true;
                    waiting.splice(0).forEach((message) => worker.postMessage(message));
                } else {
                    onAnswer(event.data);
                }
            };
            const failed = (reason) => onAnswer(JSON.stringify({ id: -1, failed: 'STEP', reason: 'the STEP worker stopped: ' + reason }));
            worker.onerror = (event) => failed(event.message || 'it could not start');
            worker.onmessageerror = () => failed('a message could not be read');
            return { post: (message) => (ready ? worker.postMessage(message) : waiting.push(message)) };
        },
    'dittocad.ui.post' : (worker, message) => worker.post(message),
    'dittocad.ui.platform' : () => navigator.platform || '',
    'dittocad.ui.hearWheel' : (heard) => {
            let held = false;
            const keys = (e) => { held = e.ctrlKey; };
            for (const type of ['keydown', 'keyup', 'pointermove', 'pointerdown']) window.addEventListener(type, keys, { capture: true, passive: true });
            window.addEventListener('wheel', (e) => {
                if (e.ctrlKey) e.preventDefault();
                heard(e.deltaY, e.ctrlKey, held);
            }, { capture: true, passive: false });
        },
    'dittocad.ui.__convertKotlinClosureToJsClosure_3' : (f, trampoline) => getCachedJsObject(f, (p0, p1, p2) => trampoline(f, p0, p1, p2)),
    'dittocad.ui.hearGestures' : (deltaOf) => {
            if (navigator.maxTouchPoints > 0) return;
            let scale = 1;
            window.addEventListener('gesturestart', (e) => { e.preventDefault(); scale = e.scale; }, { capture: true, passive: false });
            window.addEventListener('gestureend', (e) => e.preventDefault(), { capture: true, passive: false });
            window.addEventListener('gesturechange', (e) => {
                e.preventDefault();
                const deltaY = deltaOf(e.scale / scale);
                scale = e.scale;
                e.composedPath()[0].dispatchEvent(new WheelEvent('wheel', {
                    deltaY, ctrlKey: true, clientX: e.clientX, clientY: e.clientY, bubbles: true, composed: true, cancelable: true,
                }));
            }, { capture: true, passive: false });
        },
    'de.fabmax.kool.ImageBitmapOptions' : (width, height) => ({
            premultiplyAlpha: 'none',
            resizeWidth: (width != null ? width : undefined),
            resizeHeight: (height != null ? height : undefined),
            resizeQuality: (width != null ? 'high' : undefined)
        }),
    'de.fabmax.kool.input.getMovementX' : (ev) => ev.movementX,
    'de.fabmax.kool.input.getMovementY' : (ev) => ev.movementY,
    'de.fabmax.kool.input.requestCanvasPointerLock' : (canvas) => canvas.requestPointerLock(),
    'de.fabmax.kool.input.hasCanvasPointerLock' : (canvas) => document.pointerLockElement === canvas,
    'de.fabmax.kool.input.gamepad_$external_prop_getter' : (_this) => _this.gamepad,
    'de.fabmax.kool.input.GamepadEvent_$external_class_instanceof' : (x) => x instanceof GamepadEvent,
    'de.fabmax.kool.input.GamepadEvent_$external_class_get' : () => GamepadEvent,
    'de.fabmax.kool.pipeline.backend.gl.WebGlContextOptions' : (powerPreference, antialias) => ({ powerPreference: powerPreference, antialias: antialias, stencil: false }),
    'de.fabmax.kool.pipeline.backend.gl.bindBufferBase_$external_fun' : (_this, p0, p1, p2) => _this.bindBufferBase(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.gl.bindVertexArray_$external_fun' : (_this, p0) => _this.bindVertexArray(p0),
    'de.fabmax.kool.pipeline.backend.gl.blitFramebuffer_$external_fun' : (_this, p0, p1, p2, p3, p4, p5, p6, p7, p8, p9) => _this.blitFramebuffer(p0, p1, p2, p3, p4, p5, p6, p7, p8, p9),
    'de.fabmax.kool.pipeline.backend.gl.bufferData_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.bufferData(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.gl.clearBufferfv_$external_fun' : (_this, p0, p1, p2) => _this.clearBufferfv(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.gl.createVertexArray_$external_fun' : (_this, ) => _this.createVertexArray(),
    'de.fabmax.kool.pipeline.backend.gl.createQuery_$external_fun' : (_this, ) => _this.createQuery(),
    'de.fabmax.kool.pipeline.backend.gl.deleteQuery_$external_fun' : (_this, p0) => _this.deleteQuery(p0),
    'de.fabmax.kool.pipeline.backend.gl.deleteVertexArray_$external_fun' : (_this, p0) => _this.deleteVertexArray(p0),
    'de.fabmax.kool.pipeline.backend.gl.drawBuffers_$external_fun' : (_this, p0) => _this.drawBuffers(p0),
    'de.fabmax.kool.pipeline.backend.gl.drawElementsInstanced_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.drawElementsInstanced(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.gl.getQueryParameter_$external_fun' : (_this, p0, p1) => _this.getQueryParameter(p0, p1),
    'de.fabmax.kool.pipeline.backend.gl.getUniformBlockIndex_$external_fun' : (_this, p0, p1) => _this.getUniformBlockIndex(p0, p1),
    'de.fabmax.kool.pipeline.backend.gl.renderbufferStorageMultisample_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.renderbufferStorageMultisample(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.gl.texImage3D_$external_fun' : (_this, p0, p1, p2, p3, p4, p5, p6, p7, p8, p9) => _this.texImage3D(p0, p1, p2, p3, p4, p5, p6, p7, p8, p9),
    'de.fabmax.kool.pipeline.backend.gl.texSubImage3D_$external_fun' : (_this, p0, p1, p2, p3, p4, p5, p6, p7, p8, p9, p10) => _this.texSubImage3D(p0, p1, p2, p3, p4, p5, p6, p7, p8, p9, p10),
    'de.fabmax.kool.pipeline.backend.gl.texStorage2D_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.texStorage2D(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.gl.texStorage3D_$external_fun' : (_this, p0, p1, p2, p3, p4, p5) => _this.texStorage3D(p0, p1, p2, p3, p4, p5),
    'de.fabmax.kool.pipeline.backend.gl.uniformBlockBinding_$external_fun' : (_this, p0, p1, p2) => _this.uniformBlockBinding(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.gl.vertexAttribDivisor_$external_fun' : (_this, p0, p1) => _this.vertexAttribDivisor(p0, p1),
    'de.fabmax.kool.pipeline.backend.gl.vertexAttribIPointer_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.vertexAttribIPointer(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.gl.COLOR_$external_prop_getter' : (_this) => _this.COLOR,
    'de.fabmax.kool.pipeline.backend.gl.DEPTH_COMPONENT_$external_prop_getter' : (_this) => _this.DEPTH_COMPONENT,
    'de.fabmax.kool.pipeline.backend.gl.DRAW_FRAMEBUFFER_$external_prop_getter' : (_this) => _this.DRAW_FRAMEBUFFER,
    'de.fabmax.kool.pipeline.backend.gl.READ_FRAMEBUFFER_$external_prop_getter' : (_this) => _this.READ_FRAMEBUFFER,
    'de.fabmax.kool.pipeline.backend.gl.QUERY_RESULT_$external_prop_getter' : (_this) => _this.QUERY_RESULT,
    'de.fabmax.kool.pipeline.backend.gl.QUERY_RESULT_AVAILABLE_$external_prop_getter' : (_this) => _this.QUERY_RESULT_AVAILABLE,
    'de.fabmax.kool.pipeline.backend.gl.DEPTH_COMPONENT24_$external_prop_getter' : (_this) => _this.DEPTH_COMPONENT24,
    'de.fabmax.kool.pipeline.backend.gl.DEPTH_COMPONENT32F_$external_prop_getter' : (_this) => _this.DEPTH_COMPONENT32F,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_2D_ARRAY_$external_prop_getter' : (_this) => _this.TEXTURE_2D_ARRAY,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_3D_$external_prop_getter' : (_this) => _this.TEXTURE_3D,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_BASE_LEVEL_$external_prop_getter' : (_this) => _this.TEXTURE_BASE_LEVEL,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_MAX_LEVEL_$external_prop_getter' : (_this) => _this.TEXTURE_MAX_LEVEL,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_MAX_LOD_$external_prop_getter' : (_this) => _this.TEXTURE_MAX_LOD,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_MIN_LOD_$external_prop_getter' : (_this) => _this.TEXTURE_MIN_LOD,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_WRAP_R_$external_prop_getter' : (_this) => _this.TEXTURE_WRAP_R,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_COMPARE_MODE_$external_prop_getter' : (_this) => _this.TEXTURE_COMPARE_MODE,
    'de.fabmax.kool.pipeline.backend.gl.COMPARE_REF_TO_TEXTURE_$external_prop_getter' : (_this) => _this.COMPARE_REF_TO_TEXTURE,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_COMPARE_FUNC_$external_prop_getter' : (_this) => _this.TEXTURE_COMPARE_FUNC,
    'de.fabmax.kool.pipeline.backend.gl.UNIFORM_BLOCK_DATA_SIZE_$external_prop_getter' : (_this) => _this.UNIFORM_BLOCK_DATA_SIZE,
    'de.fabmax.kool.pipeline.backend.gl.UNIFORM_BUFFER_$external_prop_getter' : (_this) => _this.UNIFORM_BUFFER,
    'de.fabmax.kool.pipeline.backend.gl.UNIFORM_OFFSET_$external_prop_getter' : (_this) => _this.UNIFORM_OFFSET,
    'de.fabmax.kool.pipeline.backend.gl.INVALID_INDEX_$external_prop_getter' : (_this) => _this.INVALID_INDEX,
    'de.fabmax.kool.pipeline.backend.gl.RED_$external_prop_getter' : (_this) => _this.RED,
    'de.fabmax.kool.pipeline.backend.gl.RG_$external_prop_getter' : (_this) => _this.RG,
    'de.fabmax.kool.pipeline.backend.gl.RED_INTEGER_$external_prop_getter' : (_this) => _this.RED_INTEGER,
    'de.fabmax.kool.pipeline.backend.gl.RG_INTEGER_$external_prop_getter' : (_this) => _this.RG_INTEGER,
    'de.fabmax.kool.pipeline.backend.gl.RGB_INTEGER_$external_prop_getter' : (_this) => _this.RGB_INTEGER,
    'de.fabmax.kool.pipeline.backend.gl.RGBA_INTEGER_$external_prop_getter' : (_this) => _this.RGBA_INTEGER,
    'de.fabmax.kool.pipeline.backend.gl.R8_$external_prop_getter' : (_this) => _this.R8,
    'de.fabmax.kool.pipeline.backend.gl.RG8_$external_prop_getter' : (_this) => _this.RG8,
    'de.fabmax.kool.pipeline.backend.gl.RGB8_$external_prop_getter' : (_this) => _this.RGB8,
    'de.fabmax.kool.pipeline.backend.gl.RGBA8_$external_prop_getter' : (_this) => _this.RGBA8,
    'de.fabmax.kool.pipeline.backend.gl.R16F_$external_prop_getter' : (_this) => _this.R16F,
    'de.fabmax.kool.pipeline.backend.gl.RG16F_$external_prop_getter' : (_this) => _this.RG16F,
    'de.fabmax.kool.pipeline.backend.gl.RGB16F_$external_prop_getter' : (_this) => _this.RGB16F,
    'de.fabmax.kool.pipeline.backend.gl.RGBA16F_$external_prop_getter' : (_this) => _this.RGBA16F,
    'de.fabmax.kool.pipeline.backend.gl.R32F_$external_prop_getter' : (_this) => _this.R32F,
    'de.fabmax.kool.pipeline.backend.gl.RG32F_$external_prop_getter' : (_this) => _this.RG32F,
    'de.fabmax.kool.pipeline.backend.gl.RGB32F_$external_prop_getter' : (_this) => _this.RGB32F,
    'de.fabmax.kool.pipeline.backend.gl.RGBA32F_$external_prop_getter' : (_this) => _this.RGBA32F,
    'de.fabmax.kool.pipeline.backend.gl.R32I_$external_prop_getter' : (_this) => _this.R32I,
    'de.fabmax.kool.pipeline.backend.gl.RG32I_$external_prop_getter' : (_this) => _this.RG32I,
    'de.fabmax.kool.pipeline.backend.gl.RGB32I_$external_prop_getter' : (_this) => _this.RGB32I,
    'de.fabmax.kool.pipeline.backend.gl.RGBA32I_$external_prop_getter' : (_this) => _this.RGBA32I,
    'de.fabmax.kool.pipeline.backend.gl.R32UI_$external_prop_getter' : (_this) => _this.R32UI,
    'de.fabmax.kool.pipeline.backend.gl.RG32UI_$external_prop_getter' : (_this) => _this.RG32UI,
    'de.fabmax.kool.pipeline.backend.gl.RGB32UI_$external_prop_getter' : (_this) => _this.RGB32UI,
    'de.fabmax.kool.pipeline.backend.gl.RGBA32UI_$external_prop_getter' : (_this) => _this.RGBA32UI,
    'de.fabmax.kool.pipeline.backend.gl.R11F_G11F_B10F_$external_prop_getter' : (_this) => _this.R11F_G11F_B10F,
    'de.fabmax.kool.pipeline.backend.gl.Companion_$external_object_getInstance' : () => WebGL2RenderingContext,
    'de.fabmax.kool.pipeline.backend.gl.WebGL2RenderingContext_$external_class_instanceof' : (x) => x instanceof WebGL2RenderingContext,
    'de.fabmax.kool.pipeline.backend.gl.WebGL2RenderingContext_$external_class_get' : () => WebGL2RenderingContext,
    'de.fabmax.kool.pipeline.backend.gl.clipControlEXT_$external_fun' : (_this, p0, p1) => _this.clipControlEXT(p0, p1),
    'de.fabmax.kool.pipeline.backend.gl.LOWER_LEFT_EXT_$external_prop_getter' : (_this) => _this.LOWER_LEFT_EXT,
    'de.fabmax.kool.pipeline.backend.gl.UPPER_LEFT_EXT_$external_prop_getter' : (_this) => _this.UPPER_LEFT_EXT,
    'de.fabmax.kool.pipeline.backend.gl.NEGATIVE_ONE_TO_ONE_EXT_$external_prop_getter' : (_this) => _this.NEGATIVE_ONE_TO_ONE_EXT,
    'de.fabmax.kool.pipeline.backend.gl.ZERO_TO_ONE_EXT_$external_prop_getter' : (_this) => _this.ZERO_TO_ONE_EXT,
    'de.fabmax.kool.pipeline.backend.gl.TEXTURE_MAX_ANISOTROPY_EXT_$external_prop_getter' : (_this) => _this.TEXTURE_MAX_ANISOTROPY_EXT,
    'de.fabmax.kool.pipeline.backend.gl.MAX_TEXTURE_MAX_ANISOTROPY_EXT_$external_prop_getter' : (_this) => _this.MAX_TEXTURE_MAX_ANISOTROPY_EXT,
    'de.fabmax.kool.pipeline.backend.webgpu.isNoWgpuSupport' : () => !navigator.gpu,
    'de.fabmax.kool.platform.addFont' : (f) => document.fonts.add(f),
    'de.fabmax.kool.platform.FontFace_$external_fun' : (p0, p1) => new FontFace(p0, p1),
    'de.fabmax.kool.platform.family_$external_prop_getter' : (_this) => _this.family,
    'de.fabmax.kool.platform.load_$external_fun' : (_this, ) => _this.load(),
    'de.fabmax.kool.platform.FontFace_$external_class_instanceof' : (x) => x instanceof FontFace,
    'de.fabmax.kool.platform.FontFace_$external_class_get' : () => FontFace,
    'de.fabmax.kool.axes_$external_prop_getter' : (_this) => _this.axes,
    'de.fabmax.kool.buttons_$external_prop_getter' : (_this) => _this.buttons,
    'de.fabmax.kool.connected_$external_prop_getter' : (_this) => _this.connected,
    'de.fabmax.kool.id_$external_prop_getter' : (_this) => _this.id,
    'de.fabmax.kool.index_$external_prop_getter' : (_this) => _this.index,
    'de.fabmax.kool.mapping_$external_prop_getter' : (_this) => _this.mapping,
    'de.fabmax.kool.pressed_$external_prop_getter' : (_this) => _this.pressed,
    'de.fabmax.kool.value_$external_prop_getter' : (_this) => _this.value,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBufferDescriptor_js_code' : (size, usage, mappedAtCreation, label) => ({
        size: size,
        usage: usage,
        mappedAtCreation: mappedAtCreation,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUImageCopyBuffer_js_code' : (buffer, bytesPerRow, rowsPerImage, offset) => ({
        buffer: buffer,
        bytesPerRow: bytesPerRow,
        rowsPerImage: rowsPerImage,
        offset: offset
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUShaderModuleDescriptor_js_code' : (code, label) => ({
        code: code,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUImageCopyExternalImage' : (source) => ({source: source}),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUImageDataLayout_js_code' : (bytesPerRow, rowsPerImage, offset) => ({
        bytesPerRow: bytesPerRow,
        rowsPerImage: rowsPerImage,
        offset: offset
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUColorTargetState_js_code' : (format, blend) => ({
        format: format,
        blend: (blend != null ? blend : undefined)
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPipelineDescriptor_js_code' : (layout, vertex, fragment, depthStencil, primitive, multisample, label) => ({
        layout: layout,
        vertex: vertex,
        fragment: (fragment != null ? fragment : undefined),
        depthStencil: (depthStencil != null ? depthStencil : undefined),
        primitive: (primitive != null ? primitive : undefined),
        multisample: (multisample != null ? multisample : undefined),
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupEntry' : (binding, resource) => ({
        binding: binding,
        resource: resource
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayoutEntryBuffer' : (binding, visibility, buffer) => ({
        binding: binding,
        visibility: visibility,
        buffer: buffer
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBufferBinding_js_code' : (buffer, offset) => ({
        buffer: buffer,
        offset: offset
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBlendState' : (color, alpha) => ({
        color: color,
        alpha: alpha
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUMultisampleState_js_code' : (count, alphaToCoverageEnabled) => ({
        count: count,
        alphaToCoverageEnabled: alphaToCoverageEnabled
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURequestAdapterOptions' : (powerPreference, forceFallbackAdapter) => ({
        powerPreference: powerPreference,
        forceFallbackAdapter: forceFallbackAdapter
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUDeviceDescriptor' : (requiredFeatures, label) => ({
        requiredFeatures: requiredFeatures,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUCanvasConfiguration' : (device, format, usage, colorSpace, alphaMode) => ({
        device: device,
        format: format,
        usage: (usage != null ? usage : undefined),
        colorSpace: (colorSpace != null ? colorSpace : undefined),
        alphaMode: (alphaMode != null ? alphaMode : undefined)
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUImageCopyTexture' : (texture, mipLevel, origin) => ({
        texture: texture,
        mipLevel: mipLevel,
        origin: origin
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUTextureDescriptor' : (size, format, usage, label, mipLevelCount, sampleCount, dimension, viewFormats) => ({
        size: size,
        format: format,
        usage: usage,
        label: label,
        mipLevelCount: mipLevelCount,
        sampleCount: sampleCount,
        dimension: dimension,
        viewFormats: viewFormats
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUImageCopyTextureTagged' : (texture, mipLevel, origin) => ({
        texture: texture,
        mipLevel: mipLevel,
        origin: origin
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUVertexState' : (module, entryPoint, buffers) => ({
        module: module,
        entryPoint: entryPoint,
        buffers: buffers
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUFragmentState' : (module, entryPoint, targets) => ({
        module: module,
        entryPoint: entryPoint,
        targets: targets
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUPrimitiveState' : (topology, stripIndexFormat, frontFace, cullMode, unclippedDepth) => ({
        topology: topology,
        stripIndexFormat: (stripIndexFormat != null ? stripIndexFormat : undefined),
        frontFace: frontFace,
        cullMode: cullMode,
        unclippedDepth: unclippedDepth
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPassColorAttachment_js_code' : (view, clearValue, resolveTarget, loadOp, storeOp, label) => ({
        view: view,
        loadOp: loadOp,
        storeOp: storeOp,
        label: label,
        clearValue: (clearValue != null ? clearValue : undefined),
        resolveTarget: (resolveTarget != null ? resolveTarget : undefined)
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUDepthStencilState' : (format, depthWriteEnabled, depthCompare, depthBias, depthBiasSlopeScale, depthBiasClamp) => ({
        format: format,
        depthWriteEnabled: depthWriteEnabled,
        depthCompare: depthCompare,
        depthBias: depthBias,
        depthBiasSlopeScale: depthBiasSlopeScale,
        depthBiasClamp: depthBiasClamp
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPassDepthStencilAttachment' : (view, depthLoadOp, depthStoreOp, depthClearValue) => ({
        view: view,
        depthLoadOp: depthLoadOp,
        depthStoreOp: depthStoreOp,
        depthClearValue: depthClearValue
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUQuerySetDescriptor_js_code' : (type, count, label) => ({
        type: type,
        count: count,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUColorDict' : (r, g, b, a) => ({r: r, g: g, b: b, a: a}),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBufferBindingLayout' : (type, hasDynamicOffset, minBindingSize) => ({
        type: type,
        hasDynamicOffset: hasDynamicOffset,
        minBindingSize: minBindingSize
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBlendComponent' : (operation, srcFactor, dstFactor) => ({
        operation: operation,
        srcFactor: srcFactor,
        dstFactor: dstFactor
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUPipelineLayoutDescriptor' : (bindGroupLayouts, label) => ({
        bindGroupLayouts: bindGroupLayouts,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUComputePassTimestampWrites' : (querySet, beginningOfPassWriteIndex, endOfPassWriteIndex) => ({
        querySet: querySet,
        beginningOfPassWriteIndex: beginningOfPassWriteIndex,
        endOfPassWriteIndex: endOfPassWriteIndex
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUComputePassDescriptor_js_code' : (label, timestampWrites) => ({
        label: label,
        timestampWrites: (timestampWrites != null ? timestampWrites : undefined)
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUProgrammableStage' : (module, entryPoint) => ({
        module: module,
        entryPoint: entryPoint
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUComputePipelineDescriptor_js_code' : (layout, compute, label) => ({
        layout: layout,
        compute: compute,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPassTimestampWrites' : (querySet, beginningOfPassWriteIndex, endOfPassWriteIndex) => ({
        querySet: querySet,
        beginningOfPassWriteIndex: beginningOfPassWriteIndex,
        endOfPassWriteIndex: endOfPassWriteIndex
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUVertexAttribute' : (format, offset, shaderLocation) => ({
        format: format,
        offset: offset,
        shaderLocation: shaderLocation
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUVertexBufferLayout' : (arrayStride, attributes, stepMode) => ({
        arrayStride: arrayStride,
        attributes: attributes,
        stepMode: stepMode
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUSamplerDescriptor_js_code' : (label, addressModeU, addressModeV, addressModeW, magFilter, minFilter, mipmapFilter, lodMinClamp, lodMaxClamp, maxAnisotropy, compare) => ({
        label: label,
        addressModeU: addressModeU,
        addressModeV: addressModeV,
        addressModeW: addressModeW,
        magFilter: magFilter,
        minFilter: minFilter,
        mipmapFilter: mipmapFilter,
        lodMinClamp: lodMinClamp,
        lodMaxClamp: lodMaxClamp,
        maxAnisotropy: maxAnisotropy,
        compare: (compare != null ? compare : undefined)
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUTextureViewDescriptor' : (label, format, dimension, baseMipLevel, mipLevelCount, baseArrayLayer, arrayLayerCount) => ({
        label: label,
        format: (format != null ? format : undefined),
        dimension: (dimension != null ? dimension : undefined),
        baseMipLevel: baseMipLevel,
        mipLevelCount: (mipLevelCount != null ? mipLevelCount : undefined),
        baseArrayLayer: baseArrayLayer,
        arrayLayerCount: (arrayLayerCount != null ? arrayLayerCount : undefined)
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPassDescriptor' : (colorAttachments, depthStencilAttachment, timestampWrites, label) => ({
        colorAttachments: colorAttachments,
        depthStencilAttachment: (depthStencilAttachment != null ? depthStencilAttachment : undefined),
        timestampWrites: (timestampWrites != null ? timestampWrites : undefined),
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupDescriptor' : (layout, entries, label) => ({
        layout: layout,
        entries: entries,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayoutDescriptor' : (entries, label) => ({
        entries: entries,
        label: label
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayoutEntrySampler' : (binding, visibility, sampler) => ({
        binding: binding,
        visibility: visibility,
        sampler: sampler
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayoutEntryTexture' : (binding, visibility, texture) => ({
        binding: binding,
        visibility: visibility,
        texture: texture
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayoutEntryStorageTexture' : (binding, visibility, storageTexture) => ({
        binding: binding,
        visibility: visibility,
        storageTexture: storageTexture
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUSamplerBindingLayout' : (type) => ({
        type: type
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUTextureBindingLayout' : (sampleType, viewDimension, multisampled) => ({
        sampleType: sampleType,
        viewDimension: viewDimension,
        multisampled: multisampled
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUStorageTextureBindingLayout' : (access, format, viewDimension) => ({
        access: access,
        format: format,
        viewDimension: viewDimension
    }),
    'de.fabmax.kool.pipeline.backend.webgpu.size_$external_prop_getter' : (_this) => _this.size,
    'de.fabmax.kool.pipeline.backend.webgpu.size_$external_prop_getter_1' : (_this) => _this.size,
    'de.fabmax.kool.pipeline.backend.webgpu.format_$external_prop_getter' : (_this) => _this.format,
    'de.fabmax.kool.pipeline.backend.webgpu.mipLevelCount_$external_prop_getter' : (_this) => _this.mipLevelCount,
    'de.fabmax.kool.pipeline.backend.webgpu.features_$external_prop_getter' : (_this) => _this.features,
    'de.fabmax.kool.pipeline.backend.webgpu.requestDevice_$external_fun' : (_this, p0, isDefault0) => _this.requestDevice(isDefault0 ? undefined : p0, ),
    'de.fabmax.kool.pipeline.backend.webgpu.limits_$external_prop_getter' : (_this) => _this.limits,
    'de.fabmax.kool.pipeline.backend.webgpu.queue_$external_prop_getter' : (_this) => _this.queue,
    'de.fabmax.kool.pipeline.backend.webgpu.lost_$external_prop_getter' : (_this) => _this.lost,
    'de.fabmax.kool.pipeline.backend.webgpu.createBuffer_$external_fun' : (_this, p0) => _this.createBuffer(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createBindGroupLayout_$external_fun' : (_this, p0) => _this.createBindGroupLayout(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createPipelineLayout_$external_fun' : (_this, p0) => _this.createPipelineLayout(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createBindGroup_$external_fun' : (_this, p0) => _this.createBindGroup(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createCommandEncoder_$external_fun' : (_this, ) => _this.createCommandEncoder(),
    'de.fabmax.kool.pipeline.backend.webgpu.createComputePipeline_$external_fun' : (_this, p0) => _this.createComputePipeline(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createQuerySet_$external_fun' : (_this, p0) => _this.createQuerySet(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createRenderPipeline_$external_fun' : (_this, p0) => _this.createRenderPipeline(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createShaderModule_$external_fun' : (_this, p0) => _this.createShaderModule(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createSampler_$external_fun' : (_this, p0) => _this.createSampler(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.createTexture_$external_fun' : (_this, p0) => _this.createTexture(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.configure_$external_fun' : (_this, p0) => _this.configure(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.getCurrentTexture_$external_fun' : (_this, ) => _this.getCurrentTexture(),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUCanvasContext_$external_class_instanceof' : (x) => x instanceof GPUCanvasContext,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUCanvasContext_$external_class_get' : () => GPUCanvasContext,
    'de.fabmax.kool.pipeline.backend.webgpu.getPreferredCanvasFormat_$external_fun' : (_this, ) => _this.getPreferredCanvasFormat(),
    'de.fabmax.kool.pipeline.backend.webgpu.requestAdapter_$external_fun' : (_this, p0, isDefault0) => _this.requestAdapter(isDefault0 ? undefined : p0, ),
    'de.fabmax.kool.pipeline.backend.webgpu.forEach_$external_fun' : (_this, p0) => _this.forEach(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.reason_$external_prop_getter' : (_this) => _this.reason,
    'de.fabmax.kool.pipeline.backend.webgpu.message_$external_prop_getter' : (_this) => _this.message,
    'de.fabmax.kool.pipeline.backend.webgpu.maxComputeInvocationsPerWorkgroup_$external_prop_getter' : (_this) => _this.maxComputeInvocationsPerWorkgroup,
    'de.fabmax.kool.pipeline.backend.webgpu.maxComputeWorkgroupSizeX_$external_prop_getter' : (_this) => _this.maxComputeWorkgroupSizeX,
    'de.fabmax.kool.pipeline.backend.webgpu.maxComputeWorkgroupSizeY_$external_prop_getter' : (_this) => _this.maxComputeWorkgroupSizeY,
    'de.fabmax.kool.pipeline.backend.webgpu.maxComputeWorkgroupSizeZ_$external_prop_getter' : (_this) => _this.maxComputeWorkgroupSizeZ,
    'de.fabmax.kool.pipeline.backend.webgpu.maxComputeWorkgroupsPerDimension_$external_prop_getter' : (_this) => _this.maxComputeWorkgroupsPerDimension,
    'de.fabmax.kool.pipeline.backend.webgpu.beginComputePass_$external_fun' : (_this, p0, isDefault0) => _this.beginComputePass(isDefault0 ? undefined : p0, ),
    'de.fabmax.kool.pipeline.backend.webgpu.beginRenderPass_$external_fun' : (_this, p0) => _this.beginRenderPass(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.copyBufferToBuffer_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.copyBufferToBuffer(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.webgpu.copyTextureToBuffer_$external_fun' : (_this, p0, p1, p2) => _this.copyTextureToBuffer(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.webgpu.copyTextureToTexture_$external_fun' : (_this, p0, p1, p2) => _this.copyTextureToTexture(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.webgpu.resolveQuerySet_$external_fun' : (_this, p0, p1, p2, p3, p4) => _this.resolveQuerySet(p0, p1, p2, p3, p4),
    'de.fabmax.kool.pipeline.backend.webgpu.finish_$external_fun' : (_this, ) => _this.finish(),
    'de.fabmax.kool.pipeline.backend.webgpu.label_$external_prop_getter' : (_this) => _this.label,
    'de.fabmax.kool.pipeline.backend.webgpu.getMappedRange_$external_fun' : (_this, p0, p1, isDefault0, isDefault1) => _this.getMappedRange(isDefault0 ? undefined : p0, isDefault1 ? undefined : p1, ),
    'de.fabmax.kool.pipeline.backend.webgpu.mapAsync_$external_fun' : (_this, p0, p1, p2, isDefault0, isDefault1) => _this.mapAsync(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, ),
    'de.fabmax.kool.pipeline.backend.webgpu.unmap_$external_fun' : (_this, ) => _this.unmap(),
    'de.fabmax.kool.pipeline.backend.webgpu.destroy_$external_fun' : (_this, ) => _this.destroy(),
    'de.fabmax.kool.pipeline.backend.webgpu.MAP_READ_$external_prop_getter' : (_this) => _this.MAP_READ,
    'de.fabmax.kool.pipeline.backend.webgpu.COPY_SRC_$external_prop_getter' : (_this) => _this.COPY_SRC,
    'de.fabmax.kool.pipeline.backend.webgpu.COPY_DST_$external_prop_getter' : (_this) => _this.COPY_DST,
    'de.fabmax.kool.pipeline.backend.webgpu.INDEX_$external_prop_getter' : (_this) => _this.INDEX,
    'de.fabmax.kool.pipeline.backend.webgpu.VERTEX_$external_prop_getter' : (_this) => _this.VERTEX,
    'de.fabmax.kool.pipeline.backend.webgpu.UNIFORM_$external_prop_getter' : (_this) => _this.UNIFORM,
    'de.fabmax.kool.pipeline.backend.webgpu.STORAGE_$external_prop_getter' : (_this) => _this.STORAGE,
    'de.fabmax.kool.pipeline.backend.webgpu.INDIRECT_$external_prop_getter' : (_this) => _this.INDIRECT,
    'de.fabmax.kool.pipeline.backend.webgpu.QUERY_RESOLVE_$external_prop_getter' : (_this) => _this.QUERY_RESOLVE,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBufferUsage_$external_object_getInstance' : () => GPUBufferUsage,
    'de.fabmax.kool.pipeline.backend.webgpu.width_$external_prop_getter' : (_this) => _this.width,
    'de.fabmax.kool.pipeline.backend.webgpu.height_$external_prop_getter' : (_this) => _this.height,
    'de.fabmax.kool.pipeline.backend.webgpu.depthOrArrayLayers_$external_prop_getter' : (_this) => _this.depthOrArrayLayers,
    'de.fabmax.kool.pipeline.backend.webgpu.format_$external_prop_getter_1' : (_this) => _this.format,
    'de.fabmax.kool.pipeline.backend.webgpu.createView_$external_fun' : (_this, ) => _this.createView(),
    'de.fabmax.kool.pipeline.backend.webgpu.createView_$external_fun_1' : (_this, p0) => _this.createView(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.destroy_$external_fun_1' : (_this, ) => _this.destroy(),
    'de.fabmax.kool.pipeline.backend.webgpu.READ_$external_prop_getter' : (_this) => _this.READ,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUMapMode_$external_object_getInstance' : () => GPUMapMode,
    'de.fabmax.kool.pipeline.backend.webgpu.getBindGroupLayout_$external_fun' : (_this, p0) => _this.getBindGroupLayout(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPipeline_$external_class_instanceof' : (x) => x instanceof GPURenderPipeline,
    'de.fabmax.kool.pipeline.backend.webgpu.GPURenderPipeline_$external_class_get' : () => GPURenderPipeline,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUComputePipeline_$external_class_instanceof' : (x) => x instanceof GPUComputePipeline,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUComputePipeline_$external_class_get' : () => GPUComputePipeline,
    'de.fabmax.kool.pipeline.backend.webgpu.getCompilationInfo_$external_fun' : (_this, ) => _this.getCompilationInfo(),
    'de.fabmax.kool.pipeline.backend.webgpu.messages_$external_prop_getter' : (_this) => _this.messages,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUCompilationInfo_$external_class_instanceof' : (x) => x instanceof GPUCompilationInfo,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUCompilationInfo_$external_class_get' : () => GPUCompilationInfo,
    'de.fabmax.kool.pipeline.backend.webgpu.type_$external_prop_getter' : (_this) => _this.type,
    'de.fabmax.kool.pipeline.backend.webgpu.message_$external_prop_getter_1' : (_this) => _this.message,
    'de.fabmax.kool.pipeline.backend.webgpu.submit_$external_fun' : (_this, p0) => _this.submit(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.writeBuffer_$external_fun' : (_this, p0, p1, p2, p3, p4, isDefault0, isDefault1) => _this.writeBuffer(p0, p1, p2, isDefault0 ? undefined : p3, isDefault1 ? undefined : p4, ),
    'de.fabmax.kool.pipeline.backend.webgpu.writeTexture_$external_fun' : (_this, p0, p1, p2, p3) => _this.writeTexture(p0, p1, p2, p3),
    'de.fabmax.kool.pipeline.backend.webgpu.copyExternalImageToTexture_$external_fun' : (_this, p0, p1, p2) => _this.copyExternalImageToTexture(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayout_$external_class_instanceof' : (x) => x instanceof GPUBindGroupLayout,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUBindGroupLayout_$external_class_get' : () => GPUBindGroupLayout,
    'de.fabmax.kool.pipeline.backend.webgpu.setPipeline_$external_fun' : (_this, p0) => _this.setPipeline(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.setBindGroup_$external_fun' : (_this, p0, p1) => _this.setBindGroup(p0, p1),
    'de.fabmax.kool.pipeline.backend.webgpu.dispatchWorkgroups_$external_fun' : (_this, p0, p1, p2) => _this.dispatchWorkgroups(p0, p1, p2),
    'de.fabmax.kool.pipeline.backend.webgpu.end_$external_fun' : (_this, ) => _this.end(),
    'de.fabmax.kool.pipeline.backend.webgpu.setPipeline_$external_fun_1' : (_this, p0) => _this.setPipeline(p0),
    'de.fabmax.kool.pipeline.backend.webgpu.setIndexBuffer_$external_fun' : (_this, p0, p1, p2, p3, isDefault0, isDefault1) => _this.setIndexBuffer(p0, p1, isDefault0 ? undefined : p2, isDefault1 ? undefined : p3, ),
    'de.fabmax.kool.pipeline.backend.webgpu.setVertexBuffer_$external_fun' : (_this, p0, p1, p2, p3, isDefault0, isDefault1) => _this.setVertexBuffer(p0, p1, isDefault0 ? undefined : p2, isDefault1 ? undefined : p3, ),
    'de.fabmax.kool.pipeline.backend.webgpu.draw_$external_fun' : (_this, p0, p1, p2, p3, isDefault0, isDefault1, isDefault2) => _this.draw(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, isDefault2 ? undefined : p3, ),
    'de.fabmax.kool.pipeline.backend.webgpu.drawIndexed_$external_fun' : (_this, p0, p1, p2, p3, p4, isDefault0, isDefault1, isDefault2, isDefault3) => _this.drawIndexed(p0, isDefault0 ? undefined : p1, isDefault1 ? undefined : p2, isDefault2 ? undefined : p3, isDefault3 ? undefined : p4, ),
    'de.fabmax.kool.pipeline.backend.webgpu.drawIndexedIndirect_$external_fun' : (_this, p0, p1) => _this.drawIndexedIndirect(p0, p1),
    'de.fabmax.kool.pipeline.backend.webgpu.setBindGroup_$external_fun_1' : (_this, p0, p1) => _this.setBindGroup(p0, p1),
    'de.fabmax.kool.pipeline.backend.webgpu.setViewport_$external_fun' : (_this, p0, p1, p2, p3, p4, p5) => _this.setViewport(p0, p1, p2, p3, p4, p5),
    'de.fabmax.kool.pipeline.backend.webgpu.end_$external_fun_1' : (_this, ) => _this.end(),
    'de.fabmax.kool.pipeline.backend.webgpu.GPUTextureView_$external_class_instanceof' : (x) => x instanceof GPUTextureView,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUTextureView_$external_class_get' : () => GPUTextureView,
    'de.fabmax.kool.pipeline.backend.webgpu.COPY_SRC_$external_prop_getter_1' : (_this) => _this.COPY_SRC,
    'de.fabmax.kool.pipeline.backend.webgpu.COPY_DST_$external_prop_getter_1' : (_this) => _this.COPY_DST,
    'de.fabmax.kool.pipeline.backend.webgpu.TEXTURE_BINDING_$external_prop_getter' : (_this) => _this.TEXTURE_BINDING,
    'de.fabmax.kool.pipeline.backend.webgpu.STORAGE_BINDING_$external_prop_getter' : (_this) => _this.STORAGE_BINDING,
    'de.fabmax.kool.pipeline.backend.webgpu.RENDER_ATTACHMENT_$external_prop_getter' : (_this) => _this.RENDER_ATTACHMENT,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUTextureUsage_$external_object_getInstance' : () => GPUTextureUsage,
    'de.fabmax.kool.pipeline.backend.webgpu.COMPUTE_$external_prop_getter' : (_this) => _this.COMPUTE,
    'de.fabmax.kool.pipeline.backend.webgpu.FRAGMENT_$external_prop_getter' : (_this) => _this.FRAGMENT,
    'de.fabmax.kool.pipeline.backend.webgpu.VERTEX_$external_prop_getter_1' : (_this) => _this.VERTEX,
    'de.fabmax.kool.pipeline.backend.webgpu.GPUShaderStage_$external_object_getInstance' : () => GPUShaderStage,
    'de.fabmax.kool.platform.language_$external_prop_getter' : (_this) => _this.language,
    'de.fabmax.kool.platform.gpu_$external_prop_getter' : (_this) => _this.gpu,
    'de.fabmax.kool.platform.getGamepads_$external_fun' : (_this, ) => _this.getGamepads(),
    'de.fabmax.kool.platform.navigator_$external_prop_getter' : () => navigator,
    'com.isycat.editormodule.frame.pickFiles' : (accept) => new Promise((resolve) => {
            const input = document.createElement('input');
            input.type = 'file';
            if (accept) input.accept = accept;
            input.style.display = 'none';
            document.body.appendChild(input);
            const done = (files) => { input.remove(); resolve(files); };
            input.addEventListener('change', () => done(input.files ? Array.from(input.files) : []));
            input.addEventListener('cancel', () => done([]));
            input.click();
        }),
    'com.isycat.editormodule.frame.fileName' : (file) => file.name,
    'com.isycat.editormodule.frame.writeAt' : (path, file) => (async () => {
            const names = path.split('/').filter((name) => name.length > 0);
            const name = names.pop();
            let directory = await navigator.storage.getDirectory();
            for (const each of names) directory = await directory.getDirectoryHandle(each);
            const stream = await (await directory.getFileHandle(name, { create: true })).createWritable();
            try {
                await stream.write(file);
                await stream.close();
            } catch (e) {
                // Until it lets go of the file, nothing can delete it.
                await stream.abort().catch(() => {});
                throw e;
            }
        })(),
    'com.isycat.editormodule.frame.bytesOf' : (file) => file.arrayBuffer().then(b => new Int8Array(b)),
    'com.isycat.editormodule.frame.settled' : (promise) => promise.then(value => ({ value: value }), e => ({ why: (e && e.message) || String(e) })),
    'com.isycat.editormodule.frame.refusal' : (answer) => answer.why === undefined ? null : answer.why,
    'com.isycat.editormodule.frame.picked' : (answer) => answer.value === undefined ? null : answer.value,
    'com.isycat.editormodule.frame.picksDirectories' : () => typeof window.showDirectoryPicker === 'function',
    'com.isycat.editormodule.frame.pickHandle' : () => window.showDirectoryPicker({ mode: 'readwrite' }).catch(e => { if (e.name === 'AbortError') return null; throw e; }),
    'com.isycat.editormodule.frame.pickDirectoryFiles' : () => new Promise((resolve) => {
            const input = document.createElement('input');
            input.type = 'file';
            input.webkitdirectory = true;
            input.style.display = 'none';
            document.body.appendChild(input);
            const done = (files) => { input.remove(); resolve(files); };
            input.addEventListener('change', () => done(input.files ? Array.from(input.files) : []));
            input.addEventListener('cancel', () => done(null));
            input.click();
        }),
    'com.isycat.editormodule.frame.filesWithin' : (entry) => (async () => {
            const found = [];
            const read = async (directory, path) => {
                const reader = directory.createReader();
                for (;;) {
                    // It gives a hundred or so at a time, and none once it is through.
                    const some = await new Promise((resolve, reject) => reader.readEntries(resolve, reject));
                    if (some.length === 0) return;
                    for (const each of some) {
                        const name = path + '/' + each.name;
                        if (each.isDirectory) await read(each, name);
                        else {
                            const file = await new Promise((resolve, reject) => each.file(resolve, reject));
                            Object.defineProperty(file, 'webkitRelativePath', { value: name });
                            found.push(file);
                        }
                    }
                }
            };
            await read(entry, entry.name);
            return found;
        })(),
    'com.isycat.editormodule.frame.relativePath' : (file) => file.webkitRelativePath || file.name,
    'com.isycat.editormodule.frame.carriesFiles' : (event) => event.dataTransfer != null && Array.from(event.dataTransfer.types).includes('Files'),
    'com.isycat.editormodule.frame.carriesText' : (event) => event.dataTransfer != null && Array.from(event.dataTransfer.types).includes('text/plain')
            && !event.composedPath().some((e) => e.isContentEditable || e.tagName === 'INPUT' || e.tagName === 'TEXTAREA'),
    'com.isycat.editormodule.frame.fileCount' : (event) => Array.from(event.dataTransfer.items).filter((item) => item.kind === 'file').length,
    'com.isycat.editormodule.frame.fileKind' : (event, at) => Array.from(event.dataTransfer.items).filter((item) => item.kind === 'file')[at].type,
    'com.isycat.editormodule.frame.showEffect' : (event, effect) => {
            const allowed = event.dataTransfer.effectAllowed;
            const links = allowed === 'all' || allowed === 'uninitialized' || allowed.toLowerCase().includes('link');
            event.dataTransfer.dropEffect = effect === 'link' && !links ? 'copy' : effect;
        },
    'com.isycat.editormodule.frame.droppedFiles' : (event) => Array.from(event.dataTransfer.files),
    'com.isycat.editormodule.frame.droppedDirectories' : (event) => Array.from(event.dataTransfer.items).filter((item) => item.kind === 'file')
            .map((item) => item.webkitGetAsEntry ? item.webkitGetAsEntry() : null).filter((entry) => entry && entry.isDirectory),
    'com.isycat.editormodule.frame.droppedFilesAlone' : (event) => (() => {
            const items = Array.from(event.dataTransfer.items).filter((item) => item.kind === 'file');
            if (items.length === 0) return Array.from(event.dataTransfer.files);
            return items.filter((item) => !(item.webkitGetAsEntry && item.webkitGetAsEntry()?.isDirectory)).map((item) => item.getAsFile()).filter((file) => file);
        })(),
    'com.isycat.editormodule.frame.droppedText' : (event) => event.dataTransfer.getData('text/plain'),
    'com.isycat.editormodule.frame.canvasUnder' : (event) => event.composedPath().find((e) => e.tagName === 'CANVAS') ?? null,
    'com.isycat.editormodule.frame.leftOf' : (canvas) => canvas.getBoundingClientRect().left,
    'com.isycat.editormodule.frame.topOf' : (canvas) => canvas.getBoundingClientRect().top,
    'com.isycat.editormodule.frame.pageX' : (event) => event.clientX,
    'com.isycat.editormodule.frame.pageY' : (event) => event.clientY,
    'com.isycat.editormodule.frame.typesOutsideCompose' : (event) => (() => { const at = event.composedPath()[0]; return at instanceof Element && at.getRootNode() === document && (at.isContentEditable || at.matches('input, textarea, select')); })(),
    'dittocad.web.canvasOf' : (made) => made.firstElementChild?.shadowRoot?.querySelector('canvas') ?? null,
    'dittocad.web.hasGraphics' : () => {
            const made = document.createElement('canvas').getContext('webgl2');
            if (!made || made.isContextLost()) return false;
            made.getExtension('WEBGL_lose_context')?.loseContext();
            return true;
        },
    'dittocad.web.hasWebHid' : () => navigator.hid != null,
    'dittocad.web.requestHid' : (onDevice) => {
        navigator.hid.requestDevice({ filters: [{ usagePage: 1, usage: 8 }] })
            .then(devices => { if (devices.length > 0) onDevice(devices[0]); })
            .catch(error => console.error('WebHID: ' + error));
    },
    'dittocad.web.grantedHid' : (onDevice) => {
        navigator.hid.getDevices()
            .then(devices => {
                const device = devices.find(d => d.collections.some(c => c.usagePage === 1 && c.usage === 8));
                if (device) onDevice(device);
            })
            .catch(error => console.error('WebHID: ' + error));
    },
    'dittocad.web.watchHid' : (onConnect, onDisconnect) => {
        navigator.hid.addEventListener('connect', e => {
            if (e.device.collections.some(c => c.usagePage === 1 && c.usage === 8)) onConnect(e.device);
        });
        navigator.hid.addEventListener('disconnect', e => onDisconnect(e.device));
    },
    'dittocad.web.openHid' : (device, onReport, onOpen) => {
        device.oninputreport = e => onReport(e.reportId, e.data);
        (device.opened ? Promise.resolve() : device.open())
            .then(() => onOpen())
            .catch(error => console.error('WebHID: ' + error));
    },
    'dittocad.web.__convertKotlinClosureToJsClosure_2' : (f, trampoline) => getCachedJsObject(f, (p0, p1) => trampoline(f, p0, p1)),
    'dittocad.web.hidItems' : (device) => {
        const out = [];
        const offsets = new Map();
        const walk = (collections, inside) => collections.forEach(c => {
            const here = inside || (c.usagePage === 1 && c.usage === 8);
            (c.inputReports || []).forEach(r => r.items.forEach(item => {
                const offset = offsets.get(r.reportId) || 0;
                offsets.set(r.reportId, offset + item.reportSize * item.reportCount);
                if (!here) return;
                const usages = item.isRange
                    ? Array.from({ length: item.usageMaximum - item.usageMinimum + 1 }, (_, k) => item.usageMinimum + k)
                    : item.usages;
                out.push(r.reportId, offset, item.reportSize, item.reportCount, item.logicalMinimum, item.logicalMaximum,
                    (item.isConstant ? 1 : 0) | (item.isArray ? 2 : 0), usages.length, ...usages);
            }));
            walk(c.children || [], here);
        });
        walk(device.collections, false);
        return out;
    },
    'dittocad.web.closeHid' : (device) => { device.oninputreport = null; device.close(); },
    'dittocad.web.hidName' : (device) => device.productName || '',
    'dittocad.web.same' : (one, other) => one === other,
    'dittocad.web.byteLength' : (data) => data.byteLength,
    'dittocad.web.byteAt' : (data, at) => data.getUint8(at),
    'dittocad.web.hasWebGpu' : () => navigator.gpu != null
}

const StringConstantsProxy = new Proxy({}, {
  get(_, prop) { return prop; }
});

export { wasmTag as __TAG };

export const importObject = {
    js_code,
    intrinsics: {
        memory: new WebAssembly.Memory({ initial: 0 }),
        tag: wasmTag
    },
    "'": StringConstantsProxy,
    'wasm:js-string': d2FzbTpqcy1zdHJpbmc,
    './skiko.mjs': Li9za2lrby5tanM,
};
    