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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;

import com.sun.net.httpserver.HttpServer;

import fr.paris.lutece.portal.service.util.AppPropertiesService;

/**
 * Reading of the identifiers of an index, page by page, and update of its mappings
 */
@TestInstance( Lifecycle.PER_CLASS )
public class ElasticScanIdsTest
{
    private static final String INDEX = "formsdatasource";
    private static final String MATCH_ALL = "{\"match_all\":{}}";
    private static final String EMPTY_PAGE = "{\"pit_id\":\"p3\",\"hits\":{\"hits\":[]}}";

    private HttpServer _server;
    private final List<String> _listRequests = new CopyOnWriteArrayList<>( );

    @BeforeAll
    public void loadProperties( ) throws IOException
    {
        AppPropertiesService.load( getClass( ).getResourceAsStream( "/elastic.properties" ) );
    }

    @AfterEach
    public void stopServer( )
    {
        _server.stop( 0 );
        _listRequests.clear( );
    }

    /** Stub of Elasticsearch: the searches get the given pages, one after the other */
    private Elastic startServer( int nStatus, String... pages ) throws IOException
    {
        List<String> listPages = new ArrayList<>( List.of( pages ) );
        _server = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
        _server.createContext( "/", exchange -> {
            String strUri = exchange.getRequestURI( ).toString( );
            _listRequests.add( exchange.getRequestMethod( ) + " " + strUri + " " + new String( exchange.getRequestBody( ).readAllBytes( ), StandardCharsets.UTF_8 ) );
            String strBody = strUri.contains( "_search" ) || nStatus != 200 ? listPages.remove( 0 ) : "{\"id\":\"p1\"}";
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

    private static String page( String strPointInTime, String... ids )
    {
        List<String> listHits = new ArrayList<>( );
        for ( String strId : ids )
        {
            listHits.add( "{\"_id\":\"" + strId + "\",\"sort\":[" + strId + "]}" );
        }
        return "{\"pit_id\":\"" + strPointInTime + "\",\"timed_out\":false,\"_shards\":{\"failed\":0},\"hits\":{\"hits\":[" + String.join( ",", listHits ) + "]}}";
    }

    @Test
    public void testAllThePagesAreRead( ) throws Exception
    {
        Elastic elastic = startServer( 200, page( "p2", "1", "2" ), page( "p3", "3" ), EMPTY_PAGE );
        List<String> listIds = new ArrayList<>( );

        assertTrue( elastic.scanIds( INDEX, MATCH_ALL, listIds::add ) );

        assertEquals( List.of( "1", "2", "3" ), listIds );
        assertEquals( 5, _listRequests.size( ), _listRequests.toString( ) );
        assertTrue( _listRequests.get( 0 ).startsWith( "POST /formsdatasource/_refresh" ) );
        assertTrue( _listRequests.get( 1 ).startsWith( "POST /formsdatasource/_pit?keep_alive=" ) );
        assertTrue( _listRequests.get( 2 ).startsWith( "POST /_search" ) && !_listRequests.get( 2 ).contains( "search_after" ) );
        assertTrue( _listRequests.get( 3 ).contains( "\"search_after\":[2]" ) && _listRequests.get( 3 ).contains( "\"p2\"" ) );
        assertTrue( _listRequests.get( 4 ).contains( "\"search_after\":[3]" ) && _listRequests.get( 4 ).contains( "\"p3\"" ) );
    }

    @Test
    public void testThePredicateStopsTheReading( ) throws Exception
    {
        Elastic elastic = startServer( 200, page( "p2", "1", "2" ) );

        assertFalse( elastic.scanIds( INDEX, MATCH_ALL, strId -> !"1".equals( strId ) ) );
        assertEquals( 3, _listRequests.size( ) );
    }

    /** A part of the index that is not read must not be taken for an empty one */
    @Test
    public void testAPartialAnswerIsAFailure( ) throws Exception
    {
        Elastic elastic = startServer( 200, "{\"_shards\":{\"failed\":1},\"hits\":{\"hits\":[]}}" );
        assertThrows( ElasticClientException.class, ( ) -> elastic.scanIds( INDEX, MATCH_ALL, strId -> true ) );
    }

    @Test
    public void testMissingIndex( ) throws Exception
    {
        Elastic elastic = startServer( 404, "{\"error\":{\"type\":\"index_not_found_exception\"},\"status\":404}" );
        assertTrue( elastic.scanIds( INDEX, MATCH_ALL, strId -> false ) );
    }

    @Test
    public void testUpdateMappings( ) throws Exception
    {
        Elastic elastic = startServer( 200 );
        elastic.updateMappings( INDEX, "{\"mappings\":{\"properties\":{\"a\":{\"type\":\"long\"}}}}" );
        assertEquals( "PUT /formsdatasource/_mapping {\"properties\":{\"a\":{\"type\":\"long\"}}}", _listRequests.get( 0 ) );
    }
}
