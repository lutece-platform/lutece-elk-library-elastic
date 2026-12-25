/*
 * Copyright (c) 2002-2026, City of Paris
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *  1. Redistributions of source code must retain the above copyright notice
 *     and the following disclaimer.
 *
 *  2. Redistributions in binary form must reproduce the above copyright notice
 *     and the following disclaimer in the documentation and/or other materials
 *     provided with the distribution.
 *
 *  3. Neither the name of 'Mairie de Paris' nor 'Lutece' nor the names of its
 *     contributors may be used to endorse or promote products derived from
 *     this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 * License 1.0
 */
package fr.paris.lutece.plugins.libraryelastic.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;

import com.sun.net.httpserver.HttpServer;

import fr.paris.lutece.portal.service.util.AppPropertiesService;

/**
 * Deletion of documents in an index that does not exist: there is nothing to delete, this is not an error. The other errors are still reported.
 */
@TestInstance( Lifecycle.PER_CLASS )
public class ElasticDeleteIndexNotFoundTest
{
    private static final String INDEX = "appointmenthistorydatasource";
    private static final String QUERY = "{\"query\":{\"term\":{\"idResource\":12}}}";
    private static final String INDEX_NOT_FOUND = "{\"error\":{\"type\":\"index_not_found_exception\",\"reason\":\"no such index [" + INDEX
            + "]\",\"index\":\"" + INDEX + "\"},\"status\":404}";

    private final AtomicInteger _nCalls = new AtomicInteger( );
    private HttpServer _server;

    @BeforeAll
    public void loadProperties( ) throws IOException
    {
        AppPropertiesService.load( getClass( ).getResourceAsStream( "/elastic.properties" ) );
    }

    @AfterEach
    public void stopServer( )
    {
        if ( _server != null )
        {
            _server.stop( 0 );
        }
        _nCalls.set( 0 );
    }

    /**
     * Stub of Elasticsearch that always gives the same answer
     */
    private Elastic startServer( int nStatus, String strBody ) throws IOException
    {
        _server = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
        _server.createContext( "/", exchange -> {
            _nCalls.incrementAndGet( );
            exchange.getRequestBody( ).readAllBytes( );
            byte [ ] body = strBody.getBytes( StandardCharsets.UTF_8 );
            exchange.getResponseHeaders( ).add( "Content-Type", "application/json" );
            exchange.sendResponseHeaders( nStatus, body.length );
            try ( OutputStream out = exchange.getResponseBody( ) )
            {
                out.write( body );
            }
        } );
        _server.start( );
        return new Elastic( "http://127.0.0.1:" + _server.getAddress( ).getPort( ) + "/" );
    }

    @Test
    public void testDeleteByQueryWithoutIndex( ) throws Exception
    {
        Elastic elastic = startServer( 404, INDEX_NOT_FOUND );

        assertEquals( "", elastic.deleteByQuery( INDEX, QUERY ) );
        assertEquals( 1, _nCalls.get( ), "no other pass" );
    }

    @Test
    public void testDeleteDocumentWithoutIndex( ) throws Exception
    {
        Elastic elastic = startServer( 404, INDEX_NOT_FOUND );

        assertEquals( "", elastic.deleteDocument( INDEX, "12" ) );
    }

    /**
     * A 404 that does not come from a missing index (wrong server URL, proxy) is still an error
     */
    @Test
    public void testOtherNotFoundIsReported( ) throws Exception
    {
        Elastic elastic = startServer( 404, "<html>Not Found</html>" );

        assertThrows( ElasticClientException.class, ( ) -> elastic.deleteByQuery( INDEX, QUERY ) );
        assertThrows( ElasticClientException.class, ( ) -> elastic.deleteDocument( INDEX, "12" ) );
    }

    @Test
    public void testServerErrorIsReported( ) throws Exception
    {
        Elastic elastic = startServer( 503, "{\"error\":{\"type\":\"cluster_block_exception\"},\"status\":503}" );

        assertThrows( ElasticClientException.class, ( ) -> elastic.deleteByQuery( INDEX, QUERY ) );
        assertThrows( ElasticClientException.class, ( ) -> elastic.deleteDocument( INDEX, "12" ) );
    }
}
