/*
 * Copyright 2012 The Netty Project
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package io.netty.handler.codec.http;

import org.junit.Assert;
import org.junit.Test;

import java.util.Random;

public class DefaultHttpMessageTest {

    private static final String[] INVALID_URIS = {
            "http://localhost/\r\n",
            "/r\r\n?q=1",
            "http://localhost/\r\n?q=1",
            "/r\r\n/?q=1",
            "http://localhost/\r\n/?q=1",
            "/r\r\n",
            "http://localhost/ HTTP/1.1\r\n\r\nPOST /p HTTP/1.1\r\n\r\n",
            "/r HTTP/1.1\r\n\r\nPOST /p HTTP/1.1\r\n\r\n",
            "/ path",
            "/path ",
            " /path",
            "http://localhost/ ",
            " http://localhost/",
            "http://local host/"
    };

    private static final String[] VALID_URIS = {
            "/",
            "/path",
            "/path?query=value",
            "http://localhost/",
            "http://localhost/path",
            "*"
    };

    private static final String[] INVALID_METHODS = {
            "GET ",
            " GET",
            "G ET",
            " GET ",
            "GET\r",
            "GET\n",
            "GET\r\n",
            "GE\rT",
            "GE\nT",
            "GE\r\nT",
            "\rGET",
            "\nGET",
            "\r\nGET",
            " \r\nGET",
            "\r \nGET",
            "\r\n GET",
            "\r\nGET ",
            "\nGET ",
            "\rGET ",
            "\r GET",
            " \rGET",
            "\n GET",
            " \nGET",
            "GET \n",
            "GET \r",
            " GET\r",
            " GET\n",
            "GE\nT ",
            "GE\rT ",
            " GE\rT",
            " GE\nT"
    };

    private static final String[] VALID_METHODS = {
            "GET",
            "POST",
            "PUT",
            "HEAD",
            "DELETE",
            "OPTIONS",
            "CONNECT",
            "TRACE",
            "PATCH",
            "QUERY"
    };

    private static final String PDIGIT = "123456789";
    private static final String DIGIT = '0' + PDIGIT;
    private static final String DIGITCOLON = DIGIT + ':';
    private static final String ALPHA = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String ALPHANUM = ALPHA + DIGIT;
    private static final String ALPHANUMDOT = ALPHANUM + '.';
    private static final String UNRESERVED = ALPHANUMDOT + "-_~";
    private static final String SUBDELIMS = "$&%=!+,;'()";
    private static final String USERINFOCHARS = UNRESERVED + SUBDELIMS + ':';
    private static final String PATHCHARS = UNRESERVED + '/';
    private static final String QUERYCHARS = PATHCHARS + SUBDELIMS + '?';

    private static String validUri(Random rng) {
        String start;
        String path;
        String query;
        String fragment;
        if (rng.nextBoolean()) {
            String scheme = rng.nextBoolean() ? "http://" : "HTTP://";
            String userinfo = rng.nextBoolean() ? "" : pick(rng, USERINFOCHARS, 1, 8) + '@';
            String host;
            String port;
            switch (rng.nextInt(3)) {
            case 0:
                host = pick(rng, ALPHANUM, 1, 1) + pick(rng, ALPHANUMDOT, 1, 5);
                break;
            case 1:
                host = pick(rng, PDIGIT, 1, 1) + pick(rng, DIGIT, 0, 2) + '.' +
                        pick(rng, PDIGIT, 1, 1) + pick(rng, DIGIT, 0, 2) + '.' +
                        pick(rng, PDIGIT, 1, 1) + pick(rng, DIGIT, 0, 2) + '.' +
                        pick(rng, PDIGIT, 1, 1) + pick(rng, DIGIT, 0, 2);
                break;
            default:
                host = '[' + pick(rng, DIGITCOLON, 1, 8) + ']';
                break;
            }
            if (rng.nextBoolean()) {
                port = ':' + pick(rng, PDIGIT, 1, 1) + pick(rng, DIGIT, 0, 4);
            } else {
                port = "";
            }
            start = scheme + userinfo + host + port;
        } else {
            start = "";
        }
        path = '/' + pick(rng, PATHCHARS, 0, 8);
        if (rng.nextBoolean()) {
            query = '?' + pick(rng, QUERYCHARS, 0, 8);
        } else {
            query = "";
        }
        if (rng.nextBoolean()) {
            fragment = '#' + pick(rng, QUERYCHARS, 0, 8);
        } else {
            fragment = "";
        }
        return start + path + query + fragment;
    }

    private static String pick(Random rng, String cs, int lowerBound, int upperBound) {
        int length = lowerBound + rng.nextInt(upperBound - lowerBound + 1);
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(cs.charAt(rng.nextInt(cs.length())));
        }
        return sb.toString();
    }

    private static HttpMethod methodWithName(final String name) {
        return new HttpMethod("GET") {
            @Override
            public String toString() {
                return name;
            }
        };
    }

    private static boolean constructorRejects(HttpMethod method, String uri) {
        try {
            new DefaultHttpRequest(HttpVersion.HTTP_1_1, method, uri);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static boolean setUriRejects(HttpRequest request, String uri) {
        try {
            request.setUri(uri);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static boolean setMethodRejects(HttpRequest request, HttpMethod method) {
        try {
            request.setMethod(method);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    @Test
    public void testConstructorRejectsIllegalUri() {
        for (String uri : INVALID_URIS) {
            Assert.assertTrue(uri, constructorRejects(HttpMethod.GET, uri));
        }
    }

    @Test
    public void testSetUriRejectsIllegalUri() {
        for (String uri : INVALID_URIS) {
            HttpRequest request = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
            Assert.assertTrue(uri, setUriRejects(request, uri));
            Assert.assertEquals("/", request.getUri());
        }
    }

    @Test
    public void testRequestRejectsControlCharactersSpaceAndDelInUri() {
        for (char c = 0; c <= 0x20; c ++) {
            String uri = "/a" + c + "HTTP/1.0";
            String hex = "0x" + Integer.toHexString(c);
            Assert.assertTrue(hex, constructorRejects(HttpMethod.GET, uri));
            Assert.assertTrue(hex, setUriRejects(
                    new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/"), uri));
        }
        Assert.assertTrue(constructorRejects(HttpMethod.GET, "/a\u007FHTTP/1.0"));
        Assert.assertTrue(setUriRejects(
                new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/"), "/a\u007FHTTP/1.0"));
    }

    @Test
    public void testRequestAcceptsValidUri() {
        for (String uri : VALID_URIS) {
            Assert.assertEquals(uri, new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri).getUri());
            HttpRequest request = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
            request.setUri(uri);
            Assert.assertEquals(uri, request.getUri());
        }
    }

    @Test
    public void testConstructorAcceptsRandomValidUris() {
        Random seeds = new Random();
        for (int i = 0; i < 1000; i ++) {
            long seed = seeds.nextLong();
            String uri = validUri(new Random(seed));
            Assert.assertFalse("seed " + seed + ": " + uri, constructorRejects(HttpMethod.GET, uri));
        }
    }

    @Test
    public void testConstructorRejectsIllegalMethod() {
        for (String method : INVALID_METHODS) {
            Assert.assertTrue(method, constructorRejects(methodWithName(method), "/"));
        }
    }

    @Test
    public void testSetMethodRejectsIllegalMethod() {
        for (String method : INVALID_METHODS) {
            HttpRequest request = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
            Assert.assertTrue(method, setMethodRejects(request, methodWithName(method)));
            Assert.assertSame(HttpMethod.GET, request.getMethod());
        }
    }

    @Test
    public void testRequestAcceptsValidMethod() {
        for (String method : VALID_METHODS) {
            new DefaultHttpRequest(HttpVersion.HTTP_1_0, methodWithName(method), "/");
            new DefaultHttpRequest(HttpVersion.HTTP_1_0, new HttpMethod(method), "/");
            HttpRequest request = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
            request.setMethod(methodWithName(method));
            request.setMethod(new HttpMethod(method));
            Assert.assertEquals(method, request.getMethod().toString());
        }
    }

    @Test
    public void testHeaderRemoval() {
        HttpMessage m = new DefaultHttpRequest(
                HttpVersion.HTTP_1_1, HttpMethod.GET, "/");

        // Insert sample keys.
        for (int i = 0; i < 1000; i ++) {
            m.setHeader(String.valueOf(i), "");
        }

        // Remove in reversed order.
        for (int i = 999; i >= 0; i --) {
            m.removeHeader(String.valueOf(i));
        }

        // Check if random access returns nothing.
        for (int i = 0; i < 1000; i ++) {
            Assert.assertNull(m.getHeader(String.valueOf(i)));
        }

        // Check if sequential access returns nothing.
        Assert.assertTrue(m.getHeaders().isEmpty());
    }
}
